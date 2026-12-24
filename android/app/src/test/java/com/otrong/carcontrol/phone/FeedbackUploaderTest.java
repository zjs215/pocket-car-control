package com.otrong.carcontrol.phone;

import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.List;
import java.util.zip.GZIPInputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class FeedbackUploaderTest {

    @Test
    public void solveProofOfWorkProducesDigestWithRequiredLeadingZeroBits() throws Exception {
        String challenge = "v1.1798041600.9f3a1c2e.12.4b8e2d109a7c6f51.deadbeef";
        String nonce = FeedbackUploader.solveProofOfWork(challenge, 12, 500_000);
        byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest((challenge + ":" + nonce).getBytes(StandardCharsets.UTF_8));
        assertTrue(FeedbackUploader.hasLeadingZeroBits(digest, 12));
        assertEquals(0, digest[0] & 0xff);
        assertEquals(0, digest[1] & 0xf0);
    }

    @Test
    public void solveProofOfWorkRejectsExcessiveServerDifficulty() {
        try {
            FeedbackUploader.solveProofOfWork("v1.1.a.25.b.c", 25, 100);
            fail("Expected IOException for difficulty above MAX_ALLOWED_DIFFICULTY");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("安全阈值"));
        }
    }

    @Test
    public void gzipBase64RoundTripsDiagnosticsAndSubmitBodyIncludesBothAttachments() throws Exception {
        FeedbackUploader.Payload payload = new FeedbackUploader.Payload(
                FeedbackUploader.Category.BRAND_ADAPT,
                "MERCEDES",
                "梅赛德斯-奔驰",
                "vela",
                "0.7.9 (209)",
                "0.7.6",
                "Xiaomi 15 (Android 15 / SDK 35)",
                "奔驰 5x3 组件点击空调后状态未及时刷新",
                "wx: car_owner",
                "=== 口袋车控脱敏诊断包 ===\n运行正常",
                "{\"schema\":\"pcc-widget-snapshot/v1\",\"frames\":[]}"
        );

        JSONObject body = FeedbackUploader.buildSubmitBody(payload, "ch_token", "42");
        assertEquals("brand_adapt", body.getString("category"));
        assertEquals("MERCEDES", body.getString("brandId"));
        assertEquals("42", body.getString("nonce"));

        String inflatedDiag = gunzipBase64(body.getString("diagnosticsGzipBase64"));
        assertEquals("=== 口袋车控脱敏诊断包 ===\n运行正常", inflatedDiag);

        String inflatedSnap = gunzipBase64(body.getString("snapshotGzipBase64"));
        assertEquals("{\"schema\":\"pcc-widget-snapshot/v1\",\"frames\":[]}", inflatedSnap);
    }

    @Test
    public void localRateLimitEnforcesCooldownAndDailyCap() {
        long now = 1_000_000L;
        assertEquals("", FeedbackUploader.checkLocalRateLimit(now, List.of()));

        String cooldownMsg = FeedbackUploader.checkLocalRateLimit(now, List.of(now - 15_000L));
        assertTrue(cooldownMsg.contains("45 秒"));

        List<Long> fiveIn24h = List.of(
                now - 500_000L,
                now - 400_000L,
                now - 300_000L,
                now - 200_000L,
                now - 120_000L
        );
        String capMsg = FeedbackUploader.checkLocalRateLimit(now, fiveIn24h);
        assertTrue(capMsg.contains("24 小时内最多"));
    }

    @Test
    public void parseSubmitResponseHandlesSuccessAndCircuitBreaker429() {
        FeedbackUploader.SubmitResult ok = FeedbackUploader.parseSubmitResponse(
                200, "{\"ok\":true,\"feedbackId\":\"FB-261223-A7K2\",\"message\":\"提交成功\"}");
        assertTrue(ok.success());
        assertEquals("FB-261223-A7K2", ok.feedbackId());

        FeedbackUploader.SubmitResult throttled = FeedbackUploader.parseSubmitResponse(
                429, "{\"ok\":false,\"code\":\"DAILY_CAP_REACHED\",\"message\":\"今日在线反馈通道已满\"}");
        assertFalse(throttled.success());
        assertEquals("DAILY_CAP_REACHED", throttled.code());
        assertTrue(throttled.message().contains("已满"));
    }

    @Test
    public void formatClipboardFallbackPreservesUserSummaryDiagnosticsAndSnapshotNote() {
        String snapJson = sampleSnapshotJson("PROBE_SANDBOX", "UNLISTED", "阿维塔",
                "com.avatr.app", "3.4.1", 2, true);
        FeedbackUploader.Payload payload = new FeedbackUploader.Payload(
                FeedbackUploader.Category.BRAND_ADAPT,
                "UNLISTED",
                "未收录 · 阿维塔",
                "blueos",
                "0.8.1 (211)",
                "0.7.7",
                "vivo X200 (SDK 35)",
                "申请适配阿维塔 12 4x2 官方车控小组件",
                "",
                "ble_rssi=-74",
                snapJson
        );
        String clip = FeedbackUploader.formatClipboardFallback(payload, "网络连接超时");
        assertTrue(clip.contains("新品牌适配"));
        assertTrue(clip.contains("未收录 · 阿维塔 (UNLISTED)"));
        assertTrue(clip.contains("组件快照：已采集 阿维塔 (2 帧"));
        assertTrue(clip.contains(".pccsnap.json"));
        assertTrue(clip.contains("申请适配阿维塔 12 4x2 官方车控小组件"));
        assertTrue(clip.contains("ble_rssi=-74"));
        assertTrue(clip.contains("网络连接超时"));
    }

    @Test
    public void controlCategoryAutomaticallyAttachesAndPrechecksCurrentBoundWidgetSnapshot() {
        String activeSnap = sampleSnapshotJson("ACTIVE_BRAND", "GALAXY", "吉利银河",
                "com.geely.galaxy.app", "1.61.0", 1, false);
        String probeSnap = sampleSnapshotJson("PROBE_SANDBOX", "UNLISTED", "阿维塔",
                "com.avatr.app", "3.4.1", 2, true);

        FeedbackUploader.CategorySnapshotPlan controlPlan = FeedbackUploader.resolveCategorySnapshot(
                FeedbackUploader.Category.CONTROL,
                "",
                false,
                activeSnap,
                probeSnap,
                "吉利银河");

        assertTrue(controlPlan.hasSnapshot());
        assertTrue(controlPlan.defaultChecked());
        assertFalse(controlPlan.showUnlistedProbeFlow());
        assertEquals(activeSnap, controlPlan.snapshotJson());
        assertTrue(controlPlan.checkboxLabel().contains("附带当前组件快照"));
        assertTrue(controlPlan.checkboxLabel().contains("吉利银河"));

        // Without a bound active-brand widget, CONTROL must never silently attach an unrelated probe widget.
        FeedbackUploader.CategorySnapshotPlan unboundControlPlan = FeedbackUploader.resolveCategorySnapshot(
                FeedbackUploader.Category.CONTROL,
                "",
                false,
                "",
                probeSnap,
                "吉利银河");
        assertFalse(unboundControlPlan.hasSnapshot());
        assertFalse(unboundControlPlan.defaultChecked());
    }

    @Test
    public void brandAdaptCategoryDrivesUnlistedProbeFlowAndAttachesProbeSnapshotWhenReady() {
        String activeSnap = sampleSnapshotJson("ACTIVE_BRAND", "GALAXY", "吉利银河",
                "com.geely.galaxy.app", "1.61.0", 1, false);

        // Step 1: No probe snapshot yet -> triggers 3-step unlisted brand probe flow guide without active-brand leak.
        FeedbackUploader.CategorySnapshotPlan emptyAdaptPlan = FeedbackUploader.resolveCategorySnapshot(
                FeedbackUploader.Category.BRAND_ADAPT,
                "",
                false,
                activeSnap,
                "",
                "吉利银河");
        assertFalse(emptyAdaptPlan.hasSnapshot());
        assertTrue(emptyAdaptPlan.showUnlistedProbeFlow());

        // Step 2: Unlisted probe snapshot sampled -> attaches and pre-checks unlisted snapshot.
        String probeSnap = sampleSnapshotJson("PROBE_SANDBOX", "UNLISTED", "极石汽车",
                "com.roxmotor.carapp", "2.3.0", 3, false);
        FeedbackUploader.CategorySnapshotPlan readyAdaptPlan = FeedbackUploader.resolveCategorySnapshot(
                FeedbackUploader.Category.BRAND_ADAPT,
                "",
                false,
                activeSnap,
                probeSnap,
                "吉利银河");
        assertTrue(readyAdaptPlan.hasSnapshot());
        assertTrue(readyAdaptPlan.defaultChecked());
        assertTrue(readyAdaptPlan.showUnlistedProbeFlow());
        assertEquals(probeSnap, readyAdaptPlan.snapshotJson());
        assertTrue(readyAdaptPlan.checkboxLabel().contains("附带未收录品牌组件快照"));
        assertTrue(readyAdaptPlan.checkboxLabel().contains("极石汽车"));
        assertTrue(readyAdaptPlan.checkboxLabel().contains("3 帧"));

        // Other categories offer optional unchecked snapshot attachment.
        FeedbackUploader.CategorySnapshotPlan wearablePlan = FeedbackUploader.resolveCategorySnapshot(
                FeedbackUploader.Category.WEARABLE,
                "",
                false,
                activeSnap,
                "",
                "吉利银河");
        assertTrue(wearablePlan.hasSnapshot());
        assertFalse(wearablePlan.defaultChecked());
    }

    @Test
    public void resolveBrandIdentityAccuratelyTagsUnlistedAndUnselectedUsersWithoutDefaultBrandPollution() {
        String probeSnap = sampleSnapshotJson("PROBE_SANDBOX", "UNLISTED", "阿维塔",
                "com.avatr.app", "3.4.1", 2, true);

        // Even if app.brand defaults to GALAXY internally, an unlisted probe snapshot reports UNLISTED.
        FeedbackUploader.BrandIdentity unlistedWithSnap = FeedbackUploader.resolveBrandIdentity(
                false, BrandConfig.GALAXY, FeedbackUploader.Category.BRAND_ADAPT, probeSnap);
        assertEquals("UNLISTED", unlistedWithSnap.brandId());
        assertEquals("未收录 · 阿维塔", unlistedWithSnap.brandName());

        // Text-only brand adaptation request also tags as UNLISTED.
        FeedbackUploader.BrandIdentity unlistedTextOnly = FeedbackUploader.resolveBrandIdentity(
                true, BrandConfig.GALAXY, FeedbackUploader.Category.BRAND_ADAPT, "");
        assertEquals("UNLISTED", unlistedTextOnly.brandId());
        assertEquals("未收录品牌", unlistedTextOnly.brandName());

        // Unselected brand on non-adapt feedback tags as UNSELECTED instead of GALAXY.
        FeedbackUploader.BrandIdentity unselectedControl = FeedbackUploader.resolveBrandIdentity(
                true, BrandConfig.GALAXY, FeedbackUploader.Category.CONTROL, "");
        assertEquals("UNSELECTED", unselectedControl.brandId());
        assertEquals("未选品牌", unselectedControl.brandName());

        // Active selected brand on CONTROL reports exact brand ID & name.
        FeedbackUploader.BrandIdentity activeControl = FeedbackUploader.resolveBrandIdentity(
                false, BrandConfig.LYNKCO, FeedbackUploader.Category.CONTROL, "");
        assertEquals(BrandConfig.LYNKCO.id, activeControl.brandId());
        assertEquals(BrandConfig.LYNKCO.name, activeControl.brandName());
    }

    @Test
    public void prefillHelpersUpdateAutoHeaderWhilePreservingUserTypedNotes() {
        String snap1 = sampleSnapshotJson("PROBE_SANDBOX", "UNLISTED", "阿维塔",
                "com.avatr.app", "3.4.0", 2, true);
        FeedbackUploader.SnapshotBrief brief1 = FeedbackUploader.inspectSnapshot(snap1);
        assertNotNull(brief1);

        String prefill1 = FeedbackUploader.buildUnlistedAdaptPrefill(brief1, "希望支持阿维塔 12 车锁与空调");
        assertTrue(prefill1.contains("申请适配未收录品牌小组件：阿维塔 (v3.4.0) [com.avatr.app]"));
        assertTrue(prefill1.contains("点击动作跳官方 App 前台：是"));
        assertTrue(prefill1.endsWith("\n希望支持阿维塔 12 车锁与空调"));

        // Switching to another widget replaces only the auto-header without duplicating it or losing user notes.
        String snap2 = sampleSnapshotJson("PROBE_SANDBOX", "UNLISTED", "极石汽车",
                "com.roxmotor.carapp", "2.1.0", 3, false);
        FeedbackUploader.SnapshotBrief brief2 = FeedbackUploader.inspectSnapshot(snap2);
        String prefill2 = FeedbackUploader.buildUnlistedAdaptPrefill(brief2, prefill1);
        assertFalse(prefill2.contains("com.avatr.app"));
        assertTrue(prefill2.contains("申请适配未收录品牌小组件：极石汽车 (v2.1.0) [com.roxmotor.carapp]"));
        assertTrue(prefill2.contains("点击动作跳官方 App 前台：否"));
        assertTrue(prefill2.endsWith("\n希望支持阿维塔 12 车锁与空调"));

        assertNull(FeedbackUploader.inspectSnapshot("{\"schema\":\"invalid\"}"));
    }

    @Test
    public void parseSubmitAndStatusResponsesSupportUserTokenAndBatchStatusQueries() throws Exception {
        String token1 = "11223344556677889900aabbccddeeff";
        FeedbackUploader.SubmitResult okWithToken = FeedbackUploader.parseSubmitResponse(
                200,
                "{\"ok\":true,\"feedbackId\":\"FB-261224-K9M2\",\"userToken\":\""
                        + token1 + "\",\"message\":\"提交成功\"}");
        assertTrue(okWithToken.success());
        assertEquals("FB-261224-K9M2", okWithToken.feedbackId());
        assertEquals(token1, okWithToken.userToken());

        FeedbackHistoryStore.Entry queryable = new FeedbackHistoryStore.Entry(
                "FB-261224-K9M2", token1, 1_798_100_000_000L, "control",
                "LYNKCO", "领克", "测试摘要", "待排查", "", 0L, 0L, false);
        FeedbackHistoryStore.Entry legacyNoToken = new FeedbackHistoryStore.Entry(
                "FB-261223-OLD0", "", 1_798_000_000_000L, "other",
                "UNSELECTED", "", "旧版无查询码", "待排查", "", 0L, 0L, false);

        JSONObject reqBody = FeedbackUploader.buildStatusQueryBody(
                List.of(queryable, legacyNoToken, queryable));
        assertEquals(1, reqBody.getJSONArray("tickets").length());
        assertEquals("FB-261224-K9M2",
                reqBody.getJSONArray("tickets").getJSONObject(0).getString("feedbackId"));
        assertEquals(token1,
                reqBody.getJSONArray("tickets").getJSONObject(0).getString("userToken"));

        FeedbackUploader.StatusQueryResult statusRes = FeedbackUploader.parseStatusResponse(
                200,
                "{\"ok\":true,\"serverTime\":1798105000,\"items\":[{\"feedbackId\":\"FB-261224-K9M2\","
                        + "\"createdAt\":1798100000,\"category\":\"control\",\"categoryLabel\":\"控车异常\","
                        + "\"brandId\":\"LYNKCO\",\"brandName\":\"领克\",\"summary\":\"测试摘要\","
                        + "\"status\":\"已发布\",\"replyContent\":\"已在 v0.10.2 修复\",\"repliedAt\":1798104000,"
                        + "\"updatedAt\":1798104000}]}");
        assertTrue(statusRes.success());
        assertEquals(1, statusRes.items().size());
        assertEquals("已发布", statusRes.items().get(0).status());
        assertEquals("已在 v0.10.2 修复", statusRes.items().get(0).replyContent());
        assertEquals(1_798_104_000L, statusRes.items().get(0).repliedAtSec());
    }

    private static String sampleSnapshotJson(String source,
                                             String brandId,
                                             String appLabel,
                                             String pkg,
                                             String versionName,
                                             int framesCount,
                                             boolean redirected) {
        WidgetSnapshotDumper.EnvMeta env = new WidgetSnapshotDumper.EnvMeta(
                "0.8.1", 211, 35, false, 480, 360, 160);
        WidgetSnapshotDumper.TargetMeta target = new WidgetSnapshotDumper.TargetMeta(
                source, brandId, appLabel, pkg, 100L, versionName,
                "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
                pkg + ".WidgetProvider", "", 250, 110, "widget_4x2");
        WidgetSnapshotDumper.Session session = new WidgetSnapshotDumper.Session(env, target);
        session.setRedirectedToOfficialApp(redirected);
        WidgetSnapshotDumper.FrameSnapshot fA = new WidgetSnapshotDumper.FrameSnapshot(
                "frame_a", "2026-12-23T04:00:00Z", "widget_4x2", 2L, false, 1080, 480, List.of(), false);
        if (framesCount >= 1) session.setFrameA(fA);
        if (framesCount >= 2) session.setFrameB(fA.withLabel("frame_b"));
        if (framesCount >= 3) session.setFrameC(fA.withLabel("frame_c"));
        return session.toJsonString(0);
    }

    private static String gunzipBase64(String b64) throws IOException {
        byte[] compressed = Base64.getDecoder().decode(b64);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(compressed))) {
            byte[] buf = new byte[1024];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
        }
        return out.toString(StandardCharsets.UTF_8);
    }
}
