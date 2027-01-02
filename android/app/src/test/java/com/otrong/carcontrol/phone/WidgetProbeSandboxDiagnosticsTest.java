package com.otrong.carcontrol.phone;

import android.app.PendingIntent;

import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 unit tests for {@link WidgetProbeDiagnostics}:
 * layout mismatch attribution, field-level telemetry blocker pinpointing,
 * reflective PendingIntent extraction & foreground/background advice,
 * and slot nearest-neighbor 48x48 L1 / digest16 distance diagnostics.
 */
public class WidgetProbeSandboxDiagnosticsTest {

    private static final class FakeRemoteResponse {
        @SuppressWarnings("unused")
        private final PendingIntent mPendingIntent;

        FakeRemoteResponse(PendingIntent pendingIntent) {
            this.mPendingIntent = pendingIntent;
        }
    }

    private static final class FakeRemoteClickWrapper {
        @SuppressWarnings("unused")
        private final FakeRemoteResponse mResponse;

        FakeRemoteClickWrapper(FakeRemoteResponse response) {
            this.mResponse = response;
        }
    }

    private static BrandConfig parseTestBrandConfig(boolean foregroundLaunch) throws Exception {
        JSONObject root = new JSONObject();
        root.put("schema", 1);
        root.put("id", "TEST_DIAG");
        root.put("name", "诊断测试车");
        root.put("version", 2);
        root.put("packageName", "com.example.diagcar");
        root.put("provider", "com.example.diagcar.Widget4x2Provider");
        root.put("officialVersion", 100L);
        root.put("certificate", "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef");
        root.put("layout", "widget_car_4x2");

        JSONObject fields = new JSONObject();
        fields.put("vehicleName", "tv_car_name");
        fields.put("login", "layout_login_gate");
        fields.put("noCar", "layout_no_car_gate");
        fields.put("electric", "tv_range_km");
        fields.put("battery", "tv_soc_pct");
        fields.put("time", "tv_update_time");
        fields.put("motion", "tv_car_status");
        root.put("fields", fields);

        JSONObject controls = new JSONObject();
        controls.put("profile", "icon_buttons");
        controls.put("vehicleContainer", "layout_vehicle_main");
        controls.put("refresh", "btn_refresh");
        controls.put("iconPrefix", "ic_ctrl_");
        controls.put("foregroundLaunch", foregroundLaunch);

        org.json.JSONArray slots = new org.json.JSONArray();
        slots.put(new JSONObject()
                .put("container", "slot_lock")
                .put("icon", "iv_lock")
                .put("label", "tv_lock"));
        slots.put(new JSONObject()
                .put("container", "slot_climate")
                .put("icon", "iv_climate")
                .put("label", "tv_climate"));
        controls.put("slots", slots);

        org.json.JSONArray actions = new org.json.JSONArray();
        actions.put(new JSONObject()
                .put("id", "lock")
                .put("label", "车锁")
                .put("unlock", new org.json.JSONArray().put("lock_closed"))
                .put("lock", new org.json.JSONArray().put("lock_open")));
        actions.put(new JSONObject()
                .put("id", "climate")
                .put("label", "空调")
                .put("open", new org.json.JSONArray().put("climate_off"))
                .put("close", new org.json.JSONArray().put("climate_on")));
        controls.put("actions", actions);

        root.put("controls", controls);
        return new BrandConfig(BrandPack.parse(root));
    }

    private static WidgetSnapshotDumper.NodeSnapshot node(
            String path, String cls, String id, String vis, boolean clickable,
            String rawText, WidgetSnapshotDumper.IconSample icon) {
        String masked = SnapshotRedactor.redactText(rawText == null ? "" : rawText);
        List<String> hints = SnapshotRedactor.inferHints(cls, id, masked, "", clickable, false);
        return new WidgetSnapshotDumper.NodeSnapshot(
                path, cls, id, vis, clickable, true,
                new int[]{0, 0, 100, 100},
                masked, "", "", null, icon, "", hints);
    }

    private static int[] makeSolidIconPixels(int argb, int boxStart, int boxEnd) {
        int[] px = new int[48 * 48];
        for (int y = 0; y < 48; y++) {
            for (int x = 0; x < 48; x++) {
                if (x >= boxStart && x < boxEnd && y >= boxStart && y < boxEnd) {
                    px[y * 48 + x] = argb;
                } else {
                    px[y * 48 + x] = 0x00000000;
                }
            }
        }
        return px;
    }

    @Test
    public void reflectivePendingIntentExtractorHandlesNullAndNestedHoldersGracefully() {
        assertNull(WidgetProbeDiagnostics.extractPendingIntentFromListener(null));
        assertNull(WidgetProbeDiagnostics.extractPendingIntentFromListener(new Object()));
        FakeRemoteClickWrapper emptyWrapper = new FakeRemoteClickWrapper(new FakeRemoteResponse(null));
        assertNull(WidgetProbeDiagnostics.extractPendingIntentFromListener(emptyWrapper));
        assertEquals(WidgetProbeDiagnostics.PendingIntentKind.NONE,
                WidgetProbeDiagnostics.classifyPendingIntent(null));
    }

    @Test
    public void executionModeAdviceDistinguishesActivityVsBroadcastVsMixed() {
        assertEquals(WidgetProbeDiagnostics.ExecutionModeAdvice.RECOMMEND_FOREGROUND,
                WidgetProbeDiagnostics.deriveExecutionAdvice(3, 0, 3, 0, false));
        assertEquals(WidgetProbeDiagnostics.ExecutionModeAdvice.RECOMMEND_BACKGROUND,
                WidgetProbeDiagnostics.deriveExecutionAdvice(0, 4, 0, 4, false));
        assertEquals(WidgetProbeDiagnostics.ExecutionModeAdvice.MIXED_PER_ACTION,
                WidgetProbeDiagnostics.deriveExecutionAdvice(2, 1, 2, 1, false));
        // Control slots use Activity while refresh slot uses Broadcast -> MIXED_PER_ACTION
        assertEquals(WidgetProbeDiagnostics.ExecutionModeAdvice.MIXED_PER_ACTION,
                WidgetProbeDiagnostics.deriveExecutionAdvice(2, 0, 2, 1, false));
        // Unknown listener on older API falls back to user checkbox when checked
        assertEquals(WidgetProbeDiagnostics.ExecutionModeAdvice.USER_MARKED_FOREGROUND,
                WidgetProbeDiagnostics.deriveExecutionAdvice(0, 0, 0, 0, true));
        assertEquals(WidgetProbeDiagnostics.ExecutionModeAdvice.MANUAL_VERIFY_REQUIRED,
                WidgetProbeDiagnostics.deriveExecutionAdvice(0, 0, 0, 0, false));
    }

    @Test
    public void layoutMismatchAndLoginGateAndTimeUnparsedArePinpointedAccurately() throws Exception {
        BrandConfig config = parseTestBrandConfig(false);

        // Case 1: Wrong root layout + visible login gate
        List<WidgetSnapshotDumper.NodeSnapshot> loginNodes = new ArrayList<WidgetSnapshotDumper.NodeSnapshot>();
        loginNodes.add(node("0", "FrameLayout", "root_small_2x2", "V", false, "", null));
        loginNodes.add(node("0/0", "LinearLayout", "layout_login_gate", "V", true, "请登录", null));
        loginNodes.add(node("0/1", "LinearLayout", "layout_vehicle_main", "G", false, "", null));

        WidgetSnapshotDumper.FrameSnapshot wrongLayoutFrame = new WidgetSnapshotDumper.FrameSnapshot(
                "frame_a", "2027-01-02T02:00:00Z", "widget_car_2x2_small", 2L, false, 400, 200, loginNodes, false);

        WidgetProbeDiagnostics.DiagnosticReport report1 = WidgetProbeDiagnostics.analyze(
                config, config.packageName, wrongLayoutFrame,
                Collections.<String, WidgetProbeDiagnostics.PendingIntentKind>emptyMap(),
                Collections.<String, int[]>emptyMap(),
                Collections.<String, String>emptyMap(),
                Collections.<String, WidgetProbeDiagnostics.ReferenceIconSample>emptyMap(),
                Collections.<String>emptySet(),
                false);

        assertEquals(WidgetProbeDiagnostics.LayoutVerdict.MISMATCH, report1.layoutVerdict());
        assertTrue(report1.primaryBlockerCode().contains("layout_mismatch"));
        assertTrue(report1.primaryBlockerCode().contains("login_or_nocar_overlay"));
        assertTrue(report1.toDiagnosticText().contains("layout_login_gate"));

        // Case 2: Matched layout, login hidden, unparseable timestamp + dash energy placeholders
        List<WidgetSnapshotDumper.NodeSnapshot> unparsedTimeNodes = new ArrayList<WidgetSnapshotDumper.NodeSnapshot>();
        unparsedTimeNodes.add(node("0", "FrameLayout", "widget_car_4x2", "V", false, "", null));
        unparsedTimeNodes.add(node("0/0", "LinearLayout", "layout_login_gate", "G", false, "", null));
        unparsedTimeNodes.add(node("0/1", "LinearLayout", "layout_vehicle_main", "V", false, "", null));
        unparsedTimeNodes.add(node("0/1/0", "TextView", "tv_car_name", "V", false, "京A88888", null));
        unparsedTimeNodes.add(node("0/1/1", "TextView", "tv_update_time", "V", false, "车况信号良好", null));
        unparsedTimeNodes.add(node("0/1/2", "TextView", "tv_range_km", "V", false, "--", null));
        unparsedTimeNodes.add(node("0/1/3", "TextView", "tv_soc_pct", "V", false, "--", null));

        WidgetSnapshotDumper.FrameSnapshot timeBlockerFrame = new WidgetSnapshotDumper.FrameSnapshot(
                "frame_a", "2027-01-02T02:01:00Z", "widget_car_4x2", 3L, false, 800, 400, unparsedTimeNodes, false);

        WidgetProbeDiagnostics.DiagnosticReport report2 = WidgetProbeDiagnostics.analyze(
                config, config.packageName, timeBlockerFrame,
                Collections.<String, WidgetProbeDiagnostics.PendingIntentKind>emptyMap(),
                Collections.<String, int[]>emptyMap(),
                Collections.<String, String>emptyMap(),
                Collections.<String, WidgetProbeDiagnostics.ReferenceIconSample>emptyMap(),
                Collections.<String>emptySet(),
                false);

        assertEquals(WidgetProbeDiagnostics.LayoutVerdict.MATCHED, report2.layoutVerdict());
        assertEquals("time_unparsed", report2.primaryBlockerCode());
        // Plate number must be strictly redacted in diagnostic text & JSON
        String fullText = report2.toDiagnosticText();
        assertFalse(fullText.contains("京A88888"));
        assertTrue(fullText.contains("<PLATE>"));
        JSONObject asJson = report2.toJson();
        assertEquals("time_unparsed", asJson.getString("primaryBlockerCode"));
    }

    @Test
    public void slotDiagnosticsReportNearestNeighborL1DistanceAndPendingIntentChannels() throws Exception {
        BrandConfig config = parseTestBrandConfig(false);

        int[] lockClosedRefPx = makeSolidIconPixels(0xFFFFFFFF, 10, 38);
        String lockClosedDigest = SnapshotRedactor.computeIconDigest16(lockClosedRefPx);

        // Climate icon rendered with shifted tint -> closest to climate_off, but L1 (~16.9) exceeds 9.0 threshold
        int[] climateRefPx = makeSolidIconPixels(0xFF909090, 6, 42);
        String climateRefDigest = SnapshotRedactor.computeIconDigest16(climateRefPx);
        int[] climateLiveDarkPx = makeSolidIconPixels(0xFF505050, 6, 42);
        String climateLiveDigest = SnapshotRedactor.computeIconDigest16(climateLiveDarkPx);

        Map<String, WidgetProbeDiagnostics.ReferenceIconSample> refs =
                new LinkedHashMap<String, WidgetProbeDiagnostics.ReferenceIconSample>();
        refs.put("lock_closed", new WidgetProbeDiagnostics.ReferenceIconSample(
                "lock_closed", CarAction.LOCK, "locked", ControlDirection.UNLOCK, lockClosedDigest, lockClosedRefPx));
        refs.put("climate_off", new WidgetProbeDiagnostics.ReferenceIconSample(
                "climate_off", CarAction.CLIMATE, "", ControlDirection.OPEN, climateRefDigest, climateRefPx));

        List<WidgetSnapshotDumper.NodeSnapshot> nodes = new ArrayList<WidgetSnapshotDumper.NodeSnapshot>();
        nodes.add(node("0", "FrameLayout", "widget_car_4x2", "V", false, "", null));
        nodes.add(node("0/0", "LinearLayout", "layout_vehicle_main", "V", false, "", null));
        nodes.add(node("0/0/0", "TextView", "tv_car_name", "V", false, "我的爱车", null));
        nodes.add(node("0/0/1", "TextView", "tv_update_time", "V", false, "更新于 14:35", null));
        nodes.add(node("0/0/2", "TextView", "tv_range_km", "V", false, "420 km", null));
        nodes.add(node("0/0/3", "TextView", "tv_soc_pct", "V", false, "82%", null));
        nodes.add(node("0/1", "LinearLayout", "slot_lock", "V", true, "", null));
        nodes.add(node("0/1/0", "ImageView", "iv_lock", "V", false, "",
                new WidgetSnapshotDumper.IconSample(lockClosedDigest, "")));
        nodes.add(node("0/2", "LinearLayout", "slot_climate", "V", true, "", null));
        nodes.add(node("0/2/0", "ImageView", "iv_climate", "V", false, "",
                new WidgetSnapshotDumper.IconSample(climateLiveDigest, "")));

        WidgetSnapshotDumper.FrameSnapshot frame = new WidgetSnapshotDumper.FrameSnapshot(
                "frame_a", "2027-01-02T02:05:00Z", "widget_car_4x2", 4L, true, 800, 400, nodes, false);

        Map<String, WidgetProbeDiagnostics.PendingIntentKind> kinds =
                new LinkedHashMap<String, WidgetProbeDiagnostics.PendingIntentKind>();
        kinds.put("path:0/1", WidgetProbeDiagnostics.PendingIntentKind.ACTIVITY);
        kinds.put("path:0/2", WidgetProbeDiagnostics.PendingIntentKind.ACTIVITY);

        Map<String, int[]> livePixels = new LinkedHashMap<String, int[]>();
        livePixels.put("slot_lock", lockClosedRefPx);
        livePixels.put("slot_climate", climateLiveDarkPx);

        Set<String> changed = new LinkedHashSet<String>(Arrays.asList("slot_lock"));

        WidgetProbeDiagnostics.DiagnosticReport report = WidgetProbeDiagnostics.analyze(
                config, config.packageName, frame,
                kinds, livePixels,
                Collections.<String, String>emptyMap(),
                refs, changed, false);

        assertEquals("OK", report.primaryBlockerCode());
        assertEquals(WidgetProbeDiagnostics.ExecutionModeAdvice.RECOMMEND_FOREGROUND, report.executionAdvice());
        assertEquals(2, report.activityClickCount());
        assertEquals(2, report.slotDiagnostics().size());

        WidgetProbeDiagnostics.SlotDiagnostic lockSlot = report.slotDiagnostics().get(0);
        assertTrue(lockSlot.matchedAction().startsWith("lock"));
        assertTrue(lockSlot.changedAcrossFrames());
        assertNotNull(lockSlot.nearestIcon());
        assertEquals(0.0, lockSlot.nearestIcon().pixelL1(), 0.01);

        WidgetProbeDiagnostics.SlotDiagnostic climateSlot = report.slotDiagnostics().get(1);
        assertEquals("", climateSlot.matchedAction());
        assertNotNull(climateSlot.nearestIcon());
        assertEquals("climate_off", climateSlot.nearestIcon().refName());
        assertTrue(climateSlot.nearestIcon().pixelL1() > WidgetProbeDiagnostics.ICON_PIXEL_MATCH_THRESHOLD_L1);
        assertTrue(climateSlot.diagnosis().contains("图标像素距离超阈值"));
    }

    @Test
    public void unlistedSandboxModeDiscoversClickableCandidatesAndInfersRoles() {
        int[] lockPx = makeSolidIconPixels(0xFFFFFFFF, 12, 36);
        String lockDigest = SnapshotRedactor.computeIconDigest16(lockPx);

        List<WidgetSnapshotDumper.NodeSnapshot> nodes = new ArrayList<WidgetSnapshotDumper.NodeSnapshot>();
        nodes.add(node("0", "RelativeLayout", "root_card", "V", true, "", null));
        nodes.add(node("0/0", "ImageView", "btn_refresh", "V", true, "刷新", null));
        nodes.add(node("0/1", "LinearLayout", "btn_car_lock", "V", true, "", null));
        nodes.add(node("0/1/0", "ImageView", "iv_car_lock", "V", false, "",
                new WidgetSnapshotDumper.IconSample(lockDigest, "")));
        nodes.add(node("0/1/1", "TextView", "tv_car_lock", "V", false, "车锁", null));

        WidgetSnapshotDumper.FrameSnapshot frame = new WidgetSnapshotDumper.FrameSnapshot(
                "frame_a", "2027-01-02T02:10:00Z", "unlisted_widget_4x2", 2L, false, 800, 400, nodes, false);

        Map<String, WidgetProbeDiagnostics.PendingIntentKind> kinds =
                new LinkedHashMap<String, WidgetProbeDiagnostics.PendingIntentKind>();
        kinds.put("path:0/0", WidgetProbeDiagnostics.PendingIntentKind.BROADCAST);
        kinds.put("path:0/1", WidgetProbeDiagnostics.PendingIntentKind.ACTIVITY);

        WidgetProbeDiagnostics.DiagnosticReport report = WidgetProbeDiagnostics.analyze(
                null, "com.unlisted.evapp", frame,
                kinds,
                Collections.<String, int[]>emptyMap(),
                Collections.<String, String>emptyMap(),
                Collections.<String, WidgetProbeDiagnostics.ReferenceIconSample>emptyMap(),
                Collections.<String>emptySet(),
                false);

        assertTrue(report.sandboxMode());
        // Root card click skipped because child clickable buttons exist
        assertEquals(2, report.slotDiagnostics().size());
        // Refresh is BROADCAST while car lock is ACTIVITY -> MIXED_PER_ACTION
        assertEquals(WidgetProbeDiagnostics.ExecutionModeAdvice.MIXED_PER_ACTION, report.executionAdvice());
        assertEquals("refresh(候选)", report.slotDiagnostics().get(0).matchedAction());
        assertEquals("lock(候选)", report.slotDiagnostics().get(1).matchedAction());
        assertTrue(report.summaryBanner().contains("unlisted_widget_4x2"));
    }
}
