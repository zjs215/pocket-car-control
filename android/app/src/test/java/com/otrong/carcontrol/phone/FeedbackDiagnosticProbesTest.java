package com.otrong.carcontrol.phone;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Base64;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public final class FeedbackDiagnosticProbesTest {
    @Rule
    public final TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void keepAliveSectionFormatsStandbyBucketsHistoricalExitsForceStoppedWarningAndRedactsPlates() {
        FeedbackDiagnosticProbes.HostKeepAliveHealth host = new FeedbackDiagnosticProbes.HostKeepAliveHealth(
                "小米澎湃 OS / MIUI",
                "XIAOMI_HYPEROS",
                false,
                FeedbackDiagnosticProbes.STANDBY_BUCKET_RESTRICTED,
                true,
                true,
                false,
                true,
                true,
                false,
                false,
                false,
                List.of(
                        new FeedbackDiagnosticProbes.HistoricalExitEntry(
                                1_766_500_000_000L,
                                ProcessExitDiagnostics.REASON_EXCESSIVE_RESOURCE_USAGE,
                                ProcessExitDiagnostics.reasonLabel(ProcessExitDiagnostics.REASON_EXCESSIVE_RESOURCE_USAGE),
                                400,
                                92_160L,
                                "killed bg 粤B12345D AA:BB:CC:DD:EE:11 13912345678")
                ));
        FeedbackDiagnosticProbes.TargetOfficialAppHealth target =
                new FeedbackDiagnosticProbes.TargetOfficialAppHealth(
                        "com.cloudy.linglingbang",
                        "五菱汽车",
                        true,
                        "8.2.26",
                        80226L,
                        false,
                        true,
                        true);

        String section = FeedbackDiagnosticProbes.formatKeepAliveSection(host, target);
        assertTrue(section.contains("RESTRICTED(严格受限=45)"));
        assertTrue(section.contains("系统省电与资源策略限制(code=9, imp=400, pss=90MB)"));
        assertTrue(section.contains("强行停止态(STOPPED): true [!] 处于强行停止态"));
        assertFalse(section.contains("粤B12345D"));
        assertTrue(section.contains("[PLATE_REDACTED]"));
        assertFalse(section.contains("AA:BB:CC:DD"));
        assertTrue(section.contains("**:**:**:**:EE:11"));
        assertFalse(section.contains("13912345678"));
        assertTrue(section.contains("[PHONE_REDACTED]"));
    }

    @Test
    public void targetProviderCatalogFlagsNoWidgetPackagesAndPrivateReceiverPermissions() {
        String noWidgets = FeedbackDiagnosticProbes.formatTargetProviderCatalogSection(
                "com.geely.newenergy", true, List.of());
        assertTrue(noWidgets.contains("未注册任何桌面 AppWidgetProvider"));

        String wulingCatalog = FeedbackDiagnosticProbes.formatTargetProviderCatalogSection(
                "com.cloudy.linglingbang",
                true,
                List.of(
                        new FeedbackDiagnosticProbes.TargetWidgetProviderSpec(
                                "com.cloudy.linglingbang.widget.CarWidgetControl4x2",
                                "4×2 · 250×110dp",
                                "widget_car_control_4x2",
                                true,
                                true,
                                true,
                                "com.cloudy.linglingbang.permission.WIDGET_UPDATE"),
                        new FeedbackDiagnosticProbes.TargetWidgetProviderSpec(
                                "com.cloudy.linglingbang.widget.CarWidget2x2",
                                "2×2 · 110×110dp",
                                "widget_car_small",
                                false,
                                true,
                                true,
                                "android.permission.BIND_APPWIDGET")
                ));
        assertTrue(wulingCatalog.contains("共发现 2 个桌面组件"));
        assertTrue(wulingCatalog.contains(".widget.CarWidgetControl4x2 | 规格=4×2 · 250×110dp"));
        assertTrue(wulingCatalog.contains("com.cloudy.linglingbang.permission.WIDGET_UPDATE [私有广播锁]"));
        assertFalse(wulingCatalog.contains("BIND_APPWIDGET [私有广播锁]"));
    }

    @Test
    public void activeConfigDigestExposesBrandPackShaForegroundSwitchesAndFleetProtection() {
        FeedbackDiagnosticProbes.ActiveConfigDigest digest = new FeedbackDiagnosticProbes.ActiveConfigDigest(
                "changan-v4",
                "长安引力域",
                true,
                4,
                "9a8b7c6d5e4f",
                false,
                false,
                true,
                false,
                false,
                false,
                true,
                true,
                "RELAY_UNLOCK",
                true,
                false,
                2,
                "独立选车锚点",
                "ALLOW",
                "CUSTOM",
                4,
                1);
        String formatted = FeedbackDiagnosticProbes.formatActiveConfigDigestSection(digest);
        assertTrue(formatted.contains("changan-v4 (长安引力域) | EXTERNAL_PACK v4 sha=9a8b7c6d5e4f"));
        assertTrue(formatted.contains("前台拉起=包声明:false/开关:false"));
        assertTrue(formatted.contains("车库数=2 | 防串车=独立选车锚点/ALLOW"));
        assertTrue(formatted.contains("表盘车图=CUSTOM(排序4/隐藏1)"));
    }

    @Test
    public void controlMicroTraceRingCapturesPrePostFrameDiffOfficialFailureAndStagnantTimestamp() {
        FeedbackDiagnosticProbes.ControlMicroTraceRing ring = new FeedbackDiagnosticProbes.ControlMicroTraceRing();
        long t0 = 1_766_500_000_000L;

        // Trace 1: timeout where official widget timestamp did NOT advance
        long id1 = ring.beginTrace(
                t0, "WEAR", "climate", "btn_ac", false, false, true,
                12L, t0 - 3_600_000L, "已驻车", "off");
        ring.finishTrace(
                id1, t0 + 5_002L, FeedbackDiagnosticProbes.ControlTraceOutcome.TIMEOUT_NO_FRAME,
                12L, t0 - 3_600_000L, "已驻车", "off", "", "");

        // Trace 2: official failure flashed within 2.4s (e.g. BCM door open rejection)
        long id2 = ring.beginTrace(
                t0 + 10_000L, "GENERIC_PROXIMITY", "lock", "iv_lock", false, false, true,
                12L, t0 - 3_600_000L, "已解锁", "unlocked");
        ring.finishTrace(
                id2, t0 + 12_400L, FeedbackDiagnosticProbes.ControlTraceOutcome.OFFICIAL_FAILURE,
                14L, t0 + 12_350L, "指令执行失败", "unlocked", "指令执行失败", "");

        String section = ring.formatSection();
        assertTrue(section.contains("WEAR | climate@btn_ac | 亮屏=false/锁屏=true/跳前台=false -> 超时无新帧 (+5002ms, 帧rev+0, 官方时间未动)"));
        assertTrue(section.contains("GENERIC_PROXIMITY | lock@iv_lock | 亮屏=false/锁屏=true/跳前台=false -> 官方报错回执 (+2400ms, 帧rev+2, 官方时间已推进)"));
        assertTrue(section.contains("状态文:已解锁→指令执行失败 | 报错词=指令执行失败"));
    }

    @Test
    public void bleRssiSampleRingThrottlesMinorJitterRecordsJumpsAndPrunesThreeMinuteWindow() {
        FeedbackDiagnosticProbes.BleRssiSampleRing ring = new FeedbackDiagnosticProbes.BleRssiSampleRing();
        long base = 1_766_510_000_000L;

        ring.recordSample(base, "GENERIC", "快速扫描", false, -86, "远距");
        // 300ms later, only 1 dBm jitter, same state -> throttled out
        ring.recordSample(base + 300L, "GENERIC", "快速扫描", false, -85, "远距");
        assertEquals(1, ring.snapshot(base + 300L).size());

        // 500ms later, +8 dBm sharp approach jump -> recorded immediately despite < 1.5s
        ring.recordSample(base + 500L, "GENERIC", "快速扫描", false, -77, "远距");
        assertEquals(2, ring.snapshot(base + 500L).size());

        // 800ms later, GATT connected transition -> recorded immediately
        ring.recordSample(base + 800L, "GENERIC", "连接态测距", true, -68, "近距解锁区");
        assertEquals(3, ring.snapshot(base + 800L).size());

        FeedbackDiagnosticProbes.BleKeyEnvironmentHeader header =
                new FeedbackDiagnosticProbes.BleKeyEnvironmentHeader(
                        "GENERIC_KEY(deepal-v2)", true, true, true, "SEPARATE_BUTTONS",
                        "默认解锁=true(-75dBm)/默认闭锁=true(-85dBm)/地点方案数=1",
                        true, false, true, 0);
        String formatted = ring.formatSection(header, base + 1_000L);
        assertTrue(formatted.contains("近 3 分钟 RSSI 轨迹 (3 点, 范围 -86~-68 dBm)"));
        assertTrue(formatted.contains("GATT:-68dBm(近距解锁区)"));
        assertTrue(formatted.contains("ADV:-86dBm(远距)"));

        // 4 minutes later, stale samples expire automatically
        assertEquals(0, ring.snapshot(base + 240_000L).size());
    }

    @Test
    public void wearWireEventRingSuppressesDuplicateStatusHeartbeatsAndRetainsRealCommands() {
        FeedbackDiagnosticProbes.WearWireEventRing ring = new FeedbackDiagnosticProbes.WearWireEventRing();
        WearTransport.Session session = new WearTransport.Session(
                ModuleRegistry.Wear.BLUEOS_BLE, "AA:BB:CC:DD:EE:99", 1L);
        long t0 = 1_766_520_000_000L;

        ring.recordInbound(t0, session, "hello", "ver=0.9.3 lite=false");
        ring.recordInbound(t0 + 200L, session, "status", "");
        ring.recordInbound(t0 + 900L, session, "status", ""); // < 2s duplicate status suppressed
        ring.recordInbound(t0 + 1_400L, session, "prepare", "action=lock");
        ring.recordOutbound(t0 + 1_450L, session, "confirm", "req=prepare/lock");
        ring.recordOutbound(t0 + 3_000L, session, "send_failed", "id=req_7 · service_missing");

        assertEquals(5, ring.snapshot().size());
        String text = ring.formatSection();
        assertTrue(text.contains("表→机 BLUEOS_BLE(AA:B…E:99) | hello — ver=0.9.3 lite=false"));
        assertTrue(text.contains("机→表 BLUEOS_BLE(AA:B…E:99) | send_failed — id=req_7 · service_missing"));
        assertFalse(text.contains("AA:BB:CC:DD"));
    }

    @Test
    public void crashRecoveryStoreRetainsThreeRecentCrashesAndReadsLegacySingleObjectFile() throws Exception {
        File crashFile = new File(temp.newFolder(), CrashRecoveryStore.FILE_NAME);
        long t0 = 1_766_530_000_000L;

        // Seed a legacy single-object crash file without "history" array
        String legacyJson = "{\"timestampMs\":" + t0 + ",\"appVersion\":\"0.10.1\",\"sdkInt\":35,"
                + "\"brandId\":\"GALAXY\",\"threadName\":\"main\",\"exceptionType\":\"java.lang.IllegalStateException\","
                + "\"sanitizedTrace\":\"java.lang.IllegalStateException: legacy\\n\"}";
        Files.write(crashFile.toPath(), legacyJson.getBytes(StandardCharsets.UTF_8));

        CrashRecoveryStore store = new CrashRecoveryStore(crashFile);
        assertEquals(1, store.readActiveCrashes(t0 + 1_000L).size());

        // Record 3 more crashes -> retains newest 3, evicting the oldest legacy crash
        store.recordCrash(new IllegalArgumentException("c2"), "t2", "0.10.2", 35, "LYNKCO", t0 + 2_000L);
        store.recordCrash(new NullPointerException("c3"), "t3", "0.10.2", 35, "LYNKCO", t0 + 3_000L);
        store.recordCrash(new IndexOutOfBoundsException("c4"), "t4", "0.10.2", 35, "LYNKCO", t0 + 4_000L);

        List<CrashRecoveryStore.StoredCrash> retained = store.readActiveCrashes(t0 + 5_000L);
        assertEquals(3, retained.size());
        assertTrue(retained.get(0).exceptionType().endsWith("IndexOutOfBoundsException"));
        assertTrue(retained.get(2).exceptionType().endsWith("IllegalArgumentException"));

        String section = store.formatDiagnosticSection(t0 + 5_000L);
        assertTrue(section.contains("[闪退 #1/3]"));
        assertTrue(section.contains("[闪退 #3/3]"));
        assertFalse(section.contains("IllegalStateException: legacy"));
    }

    @Test
    public void bleKeyCategoryAutoPrechecksBoundSnapshotAndSymptomTagsComposeCleanly() throws Exception {
        WidgetSnapshotDumper.EnvMeta env = new WidgetSnapshotDumper.EnvMeta(
                "0.10.2", 232, 35, false, 480, 360, 160);
        WidgetSnapshotDumper.TargetMeta target = new WidgetSnapshotDumper.TargetMeta(
                "ACTIVE_BRAND", "deepal-v2", "深蓝汽车", "com.changan.deepal", 300L, "3.1.0",
                "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
                "com.changan.deepal.CarWidget4x2", "", 250, 110, "widget_4x2");
        WidgetSnapshotDumper.Session session = new WidgetSnapshotDumper.Session(env, target);
        session.setFrameA(new WidgetSnapshotDumper.FrameSnapshot(
                "frame_a", "2026-12-25T00:00:00Z", "widget_4x2", 1L, false, 1080, 480, List.of(), false));
        String activeSnap = session.toJsonString(0);

        FeedbackUploader.CategorySnapshotPlan blePlan = FeedbackUploader.resolveCategorySnapshot(
                FeedbackUploader.Category.BLE_KEY, "", false, activeSnap, "", "深蓝汽车");
        assertTrue(blePlan.hasSnapshot());
        assertTrue(blePlan.defaultChecked());
        assertTrue(blePlan.checkboxLabel().contains("附带当前车锁关联组件快照"));

        // Symptom tag composition preserves follow-up ticket header, unlisted auto-header, and user notes
        String followDraft = "【关联单号 FB-261224-4QTR】 手表型号 vivo WATCH GT";
        String taggedFollow = FeedbackUploader.applySymptomTags(
                followDraft, List.of("息屏或退后台断连", "表端黑屏或卡加载"));
        assertEquals("【关联单号 FB-261224-4QTR】 【现象：息屏或退后台断连、表端黑屏或卡加载】 手表型号 vivo WATCH GT",
                taggedFollow);
        assertEquals(
                List.of("息屏或退后台断连", "表端黑屏或卡加载"),
                FeedbackUploader.extractSelectedSymptomTags(
                        taggedFollow,
                        FeedbackUploader.symptomPresetsForCategory(FeedbackUploader.Category.WEARABLE)));

        // Clearing tags restores exact original user text & follow-up prefix
        assertEquals(followDraft, FeedbackUploader.applySymptomTags(taggedFollow, List.of()));

        // Unlisted auto-header stays on line 1 while symptom tag sits on line 2
        FeedbackUploader.SnapshotBrief unlistedBrief = FeedbackUploader.inspectSnapshot(
                activeSnap.replace("\"ACTIVE_BRAND\"", "\"PROBE_SANDBOX\"").replace("\"deepal-v2\"", "\"UNLISTED\""));
        assertNotNull(unlistedBrief);
        String unlistedDraft = FeedbackUploader.buildUnlistedAdaptPrefill(unlistedBrief, "车型 S07");
        String taggedUnlisted = FeedbackUploader.applySymptomTags(unlistedDraft, List.of("申请新品牌适配"));
        assertTrue(taggedUnlisted.startsWith("申请适配未收录品牌小组件："));
        assertTrue(taggedUnlisted.contains("\n【现象：申请新品牌适配】 车型 S07"));

        // Full extended bundle Gzip overhead stays compact (< 4 KB)
        WearDiagnostics.ExtendedProbeSections probes = new WearDiagnostics.ExtendedProbeSections(
                "宿主ROM: 小米澎湃 OS\n",
                "规则来源: deepal-v2\n",
                "目标包 com.changan.deepal 共发现 1 个桌面组件\n",
                "本次会话暂无控车微窗口采样\n",
                "近 3 分钟 RSSI 轨迹: 暂无测距样本\n",
                "本次会话暂无穿戴跨端报文记录\n");
        String fullBundle = WearDiagnostics.formatSanitizedDiagnosticBundle(
                "0.10.2", 35, "Xiaomi 15", "VELA", true, "应用已连接", false, false,
                "穿戴模式: 小米穿戴\n", "品牌: DEEPAL\n", probes, List.of(), List.of(), List.of(), "");
        assertTrue(fullBundle.contains("--- 双端保活、权限与退出死因断面 ---"));
        assertTrue(fullBundle.contains("--- 目标车企包桌面组件与广播权限全量清单 ---"));
        assertTrue(fullBundle.contains("--- 控车微窗口前后帧变化黑匣子（最多 10 条） ---"));
        assertTrue(fullBundle.contains("--- 蓝牙钥匙近 3 分钟 RSSI 与标定黑匣子 ---"));
        assertTrue(fullBundle.contains("--- 穿戴跨端最近报文黑匣子（最多 30 条） ---"));
        byte[] compressed = Base64.getDecoder().decode(FeedbackUploader.gzipBase64(fullBundle));
        assertTrue("Gzipped diagnostic bundle should stay < 4 KB", compressed.length < 4096);
    }
}
