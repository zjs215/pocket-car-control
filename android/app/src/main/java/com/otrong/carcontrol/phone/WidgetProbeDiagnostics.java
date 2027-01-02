package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.app.PendingIntent;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Self-contained visual & textual diagnostic analyzer for {@link WidgetProbeSandbox}.
 *
 * <p>Attributes why an active {@link BrandConfig} / {@link BrandPack} fails to parse telemetry or
 * match control slots (layout mismatch, login/no-car gate, unparsed timestamp, missing energy
 * node, or icon distance exceeding threshold with exact nearest-neighbor L1 / digest16 distance),
 * and inspects live {@link View} click listeners via reflection to classify {@link PendingIntent}
 * dispatch types ({@code Activity} vs {@code Broadcast} vs {@code Service}) for zero-whitelist
 * foreground/background execution guidance.
 */
final class WidgetProbeDiagnostics {
    static final double ICON_PIXEL_MATCH_THRESHOLD_L1 = 9.0;
    private static final int ICON_SIZE = 48;

    private WidgetProbeDiagnostics() {}

    enum PendingIntentKind {
        ACTIVITY("Activity(前台跳转)"),
        BROADCAST("Broadcast(后台广播)"),
        FOREGROUND_SERVICE("FgService(前台服务)"),
        SERVICE("Service(后台服务)"),
        CALLBACK_ONLY("Listener(系统代理/未知类型)"),
        NONE("无点击监听"),
        UNKNOWN("未探测");

        final String label;

        PendingIntentKind(String label) {
            this.label = label;
        }

        boolean isForegroundJump() {
            return this == ACTIVITY;
        }

        boolean isBackgroundDirect() {
            return this == BROADCAST || this == SERVICE || this == FOREGROUND_SERVICE;
        }
    }

    enum ExecutionModeAdvice {
        RECOMMEND_FOREGROUND("foreground", "检测到车控按钮使用 PendingIntent.getActivity，建议前后台策略设为 foreground（自动拉起前台执行，免手写白名单）"),
        RECOMMEND_BACKGROUND("background", "可点车控槽位均为 Broadcast/Service，支持后台静默直发（executionMode=background）"),
        MIXED_PER_ACTION("mixed", "同时存在 Activity 前台跳转槽位与 Broadcast 后台槽位，建议按槽位自动分流（刷新走后台、Activity 车控走前台）"),
        USER_MARKED_FOREGROUND("foreground", "已手动勾选「点击后跳转官方 App 前台」，建议按 executionMode=foreground 处理"),
        MANUAL_VERIFY_REQUIRED("auto", "当前系统版本或代理监听未直接暴露 PendingIntent 类型，建议在沙盒内实点一次车控按钮观察是否跳前台（首击自学习可自动记住）");

        final String modeCode;
        final String summary;

        ExecutionModeAdvice(String modeCode, String summary) {
            this.modeCode = modeCode;
            this.summary = summary;
        }
    }

    enum LayoutVerdict {
        MATCHED,
        MISMATCH,
        EMPTY_LAYOUT,
        UNBOUND_SANDBOX
    }

    record ReferenceIconSample(String name, CarAction action, String lockState,
                               ControlDirection direction, String digest16, int[] pixels48) {}

    record NearestIconHint(String refName, CarAction action, double pixelL1,
                           int alphaHamming, int dhashHamming) {
        String formatCompact() {
            StringBuilder sb = new StringBuilder();
            sb.append(refName);
            if (action != null) {
                sb.append('(').append(action.id).append(')');
            }
            if (Double.isFinite(pixelL1) && pixelL1 >= 0.0) {
                sb.append(String.format(Locale.ROOT, " L1=%.1f", pixelL1));
            }
            if (alphaHamming >= 0 && dhashHamming >= 0) {
                sb.append(" dA=").append(alphaHamming).append("/dH=").append(dhashHamming);
            }
            return sb.toString();
        }
    }

    record FieldCheck(String role, List<String> configuredIds, String matchedId,
                      String status, String visibility, String redactedValue, String hint) {
        JSONObject toJson() throws JSONException {
            return new JSONObject()
                    .put("role", role)
                    .put("configuredIds", new JSONArray(configuredIds))
                    .put("matchedId", matchedId)
                    .put("status", status)
                    .put("visibility", visibility)
                    .put("redactedValue", redactedValue)
                    .put("hint", hint);
        }
    }

    record SlotDiagnostic(String slotKey, String path, String iconId, String containerStatus,
                          PendingIntentKind pendingIntentKind, String redactedLabel,
                          String digest16, String matchedAction, boolean changedAcrossFrames,
                          NearestIconHint nearestIcon, String diagnosis) {
        String shortDigest() {
            if (digest16 == null || digest16.isEmpty()) return "-";
            int colon = digest16.indexOf(':');
            if (colon > 12 && colon + 9 <= digest16.length()) {
                return digest16.substring(0, 8) + "…:" + digest16.substring(colon + 1, colon + 9);
            }
            return digest16.length() > 18 ? digest16.substring(0, 18) + "…" : digest16;
        }

        JSONObject toJson() throws JSONException {
            JSONObject obj = new JSONObject()
                    .put("slotKey", slotKey)
                    .put("path", path)
                    .put("iconId", iconId)
                    .put("containerStatus", containerStatus)
                    .put("pendingIntentKind", pendingIntentKind.name())
                    .put("redactedLabel", redactedLabel)
                    .put("digest16", digest16)
                    .put("matchedAction", matchedAction)
                    .put("changedAcrossFrames", changedAcrossFrames)
                    .put("diagnosis", diagnosis);
            if (nearestIcon != null) {
                JSONObject near = new JSONObject()
                        .put("refName", nearestIcon.refName())
                        .put("action", nearestIcon.action() == null ? "" : nearestIcon.action().id)
                        .put("alphaHamming", nearestIcon.alphaHamming())
                        .put("dhashHamming", nearestIcon.dhashHamming());
                if (Double.isFinite(nearestIcon.pixelL1()) && nearestIcon.pixelL1() >= 0.0) {
                    near.put("pixelL1", Math.round(nearestIcon.pixelL1() * 100.0) / 100.0);
                }
                obj.put("nearestIcon", near);
            }
            return obj;
        }
    }

    record DiagnosticReport(boolean sandboxMode,
                            String brandId,
                            String packageName,
                            LayoutVerdict layoutVerdict,
                            List<String> expectedLayouts,
                            String actualLayout,
                            String primaryBlockerCode,
                            String primaryBlockerDetail,
                            ExecutionModeAdvice executionAdvice,
                            int activityClickCount,
                            int broadcastOrServiceClickCount,
                            List<FieldCheck> fieldChecks,
                            List<SlotDiagnostic> slotDiagnostics) {

        String summaryBanner() {
            StringBuilder sb = new StringBuilder();
            if (!sandboxMode) {
                sb.append("布局核验：");
                if (layoutVerdict == LayoutVerdict.MATCHED) {
                    sb.append("已命中 ").append(actualLayout);
                } else if (layoutVerdict == LayoutVerdict.MISMATCH) {
                    sb.append("不匹配（期望 ").append(String.join("/", expectedLayouts))
                            .append("，实测 ").append(actualLayout.isEmpty() ? "空" : actualLayout).append("）");
                } else {
                    sb.append(actualLayout.isEmpty() ? "待渲染" : actualLayout);
                }
                sb.append('\n');
                sb.append("车况归因：").append(primaryBlockerDetail).append('\n');
            } else {
                sb.append("组件布局：").append(actualLayout.isEmpty() ? "待渲染" : actualLayout)
                        .append(" · 可点候选 ").append(slotDiagnostics.size()).append(" 项\n");
            }
            sb.append("前后台嗅探：").append(executionAdvice.modeCode)
                    .append("（Activity=").append(activityClickCount)
                    .append(", 后台Broadcast/Service=").append(broadcastOrServiceClickCount).append("）");
            if (!sandboxMode && !slotDiagnostics.isEmpty()) {
                int matched = 0;
                for (SlotDiagnostic s : slotDiagnostics) {
                    if (!s.matchedAction().isEmpty()) matched++;
                }
                sb.append("\n槽位命中：").append(matched).append('/').append(slotDiagnostics.size()).append(" 个车控槽位已识别动作");
            }
            return sb.toString();
        }

        String toDiagnosticText() {
            StringBuilder sb = new StringBuilder();
            sb.append("=== 口袋车控 · 小组件零隐私适配诊断报告 ===\n");
            sb.append("模式：").append(sandboxMode ? "未收录品牌探测沙盒 (PROBE_SANDBOX)" : "已绑定品牌实时归因 (" + brandId + ")").append('\n');
            sb.append("目标包名：").append(packageName.isEmpty() ? "-" : packageName).append('\n');
            sb.append("当前根布局：").append(actualLayout.isEmpty() ? "(未解析)" : actualLayout);
            if (!expectedLayouts.isEmpty()) {
                sb.append(" | 期望布局：").append(String.join(" / ", expectedLayouts))
                        .append(" -> ").append(layoutVerdict.name());
            }
            sb.append('\n');
            sb.append("前后台建议：[").append(executionAdvice.modeCode).append("] ").append(executionAdvice.summary).append('\n');
            sb.append("点击通道统计：Activity=").append(activityClickCount)
                    .append("，Broadcast/Service=").append(broadcastOrServiceClickCount).append('\n');

            if (!sandboxMode) {
                sb.append("主阻塞码：").append(primaryBlockerCode.isEmpty() ? "OK" : primaryBlockerCode)
                        .append(" — ").append(primaryBlockerDetail).append('\n');
                sb.append("\n[字段级车况映射核查]\n");
                if (fieldChecks.isEmpty()) {
                    sb.append("  (当前品牌无声明式车况字段)\n");
                } else {
                    for (FieldCheck fc : fieldChecks) {
                        sb.append("  - ").append(fc.role())
                                .append(" ").append(fc.configuredIds())
                                .append(" -> ").append(fc.status());
                        if (!fc.matchedId().isEmpty()) {
                            sb.append(" @").append(fc.matchedId()).append('[').append(fc.visibility()).append(']');
                        }
                        if (!fc.redactedValue().isEmpty()) {
                            sb.append(" val=\"").append(fc.redactedValue()).append('"');
                        }
                        if (!fc.hint().isEmpty()) {
                            sb.append(" · ").append(fc.hint());
                        }
                        sb.append('\n');
                    }
                }
            }

            sb.append("\n[槽位与可点控件诊断]\n");
            if (slotDiagnostics.isEmpty()) {
                sb.append("  (当前帧未发现可见可点槽位)\n");
            } else {
                for (SlotDiagnostic slot : slotDiagnostics) {
                    sb.append("  - ").append(slot.slotKey());
                    if (!slot.path().isEmpty()) {
                        sb.append(" (path=").append(slot.path()).append(')');
                    }
                    sb.append(" [").append(slot.containerStatus()).append("]")
                            .append(" PI=").append(slot.pendingIntentKind().label);
                    if (!slot.redactedLabel().isEmpty()) {
                        sb.append(" text=\"").append(slot.redactedLabel()).append('"');
                    }
                    if (!slot.digest16().isEmpty()) {
                        sb.append(" digest16=").append(slot.shortDigest());
                    }
                    if (slot.changedAcrossFrames()) {
                        sb.append(" [多帧状态变化]");
                    }
                    if (!slot.matchedAction().isEmpty()) {
                        sb.append(" => 命中 ").append(slot.matchedAction());
                    }
                    if (slot.nearestIcon() != null) {
                        sb.append(" | 最近邻: ").append(slot.nearestIcon().formatCompact());
                    }
                    if (!slot.diagnosis().isEmpty()) {
                        sb.append(" · ").append(slot.diagnosis());
                    }
                    sb.append('\n');
                }
            }
            return sb.toString().trim();
        }

        JSONObject toJson() throws JSONException {
            JSONArray fieldsArr = new JSONArray();
            for (FieldCheck fc : fieldChecks) {
                fieldsArr.put(fc.toJson());
            }
            JSONArray slotsArr = new JSONArray();
            for (SlotDiagnostic sd : slotDiagnostics) {
                slotsArr.put(sd.toJson());
            }
            return new JSONObject()
                    .put("sandboxMode", sandboxMode)
                    .put("brandId", brandId)
                    .put("packageName", packageName)
                    .put("layoutVerdict", layoutVerdict.name())
                    .put("expectedLayouts", new JSONArray(expectedLayouts))
                    .put("actualLayout", actualLayout)
                    .put("primaryBlockerCode", primaryBlockerCode)
                    .put("primaryBlockerDetail", primaryBlockerDetail)
                    .put("executionModeAdvice", executionAdvice.modeCode)
                    .put("executionModeSummary", executionAdvice.summary)
                    .put("activityClickCount", activityClickCount)
                    .put("broadcastOrServiceClickCount", broadcastOrServiceClickCount)
                    .put("fieldChecks", fieldsArr)
                    .put("slotDiagnostics", slotsArr);
        }
    }

    /**
     * Live entrypoint used by {@link WidgetProbeSandbox} for both sandbox and active-brand modes.
     */
    static DiagnosticReport diagnoseLive(Context context,
                                         boolean sandboxMode,
                                         BrandConfig activeBrand,
                                         View liveHostView,
                                         WidgetSnapshotDumper.Session session,
                                         WidgetSnapshotDumper.FrameSnapshot liveFrame) {
        WidgetSnapshotDumper.FrameSnapshot frame = liveFrame;
        if (frame == null && session != null) {
            frame = session.frameC() != null ? session.frameC()
                    : (session.frameB() != null ? session.frameB() : session.frameA());
        }
        String pkg = "";
        if (!sandboxMode && activeBrand != null && activeBrand.packageName != null) {
            pkg = activeBrand.packageName;
        } else if (session != null && session.target() != null) {
            pkg = session.target().packageName();
        }

        Map<String, PendingIntentKind> liveKinds = inspectLiveViewPendingIntents(liveHostView);
        Map<String, int[]> liveSlotPixels = new LinkedHashMap<>();
        Map<String, String> liveActionMatches = new LinkedHashMap<>();
        Map<String, ReferenceIconSample> referenceIcons = Collections.emptyMap();

        if (!sandboxMode && activeBrand != null && context != null) {
            referenceIcons = loadReferenceIconsFromPackage(context, activeBrand);
            if (liveHostView != null) {
                collectLiveSlotMatchesAndPixels(context, activeBrand, liveHostView, liveSlotPixels, liveActionMatches);
            }
        }

        Set<String> changedNodes = collectMultiFrameChangedNodeIds(session);
        boolean userMarkedRedirect = session != null && session.redirectedToOfficialApp();
        return analyze(
                sandboxMode ? null : activeBrand,
                pkg,
                frame,
                liveKinds,
                liveSlotPixels,
                liveActionMatches,
                referenceIcons,
                changedNodes,
                userMarkedRedirect);
    }

    /**
     * Pure offline entrypoint for deterministic unit testing and snapshot-only diagnosis.
     */
    static DiagnosticReport analyze(BrandConfig config,
                                    String fallbackPackageName,
                                    WidgetSnapshotDumper.FrameSnapshot frame,
                                    Map<String, PendingIntentKind> clickKindsByNodeKey,
                                    Map<String, int[]> slotPixelsByIdOrPath,
                                    Map<String, String> liveMatchedActionsBySlot,
                                    Map<String, ReferenceIconSample> referenceIcons,
                                    Set<String> changedNodeIdsOrPaths,
                                    boolean redirectedToOfficialApp) {
        boolean sandboxMode = (config == null);
        String brandId = sandboxMode ? "" : (config.id == null ? "" : config.id);
        String pkg = !sandboxMode && config.packageName != null && !config.packageName.isEmpty()
                ? config.packageName
                : (fallbackPackageName == null ? "" : fallbackPackageName);
        String actualLayout = frame == null || frame.rootLayout() == null ? "" : frame.rootLayout();

        Map<String, PendingIntentKind> kinds = clickKindsByNodeKey == null
                ? Collections.emptyMap() : clickKindsByNodeKey;
        Map<String, int[]> slotPixels = slotPixelsByIdOrPath == null
                ? Collections.emptyMap() : slotPixelsByIdOrPath;
        Map<String, String> liveMatches = liveMatchedActionsBySlot == null
                ? Collections.emptyMap() : liveMatchedActionsBySlot;
        Map<String, ReferenceIconSample> refs = referenceIcons == null
                ? Collections.emptyMap() : referenceIcons;
        Set<String> changedSet = changedNodeIdsOrPaths == null
                ? Collections.emptySet() : changedNodeIdsOrPaths;

        List<String> expectedLayouts = collectExpectedLayouts(config);
        LayoutVerdict layoutVerdict = evaluateLayoutVerdict(sandboxMode, expectedLayouts, actualLayout);

        List<WidgetSnapshotDumper.NodeSnapshot> nodes = frame == null || frame.nodes() == null
                ? Collections.emptyList() : frame.nodes();
        Map<String, List<WidgetSnapshotDumper.NodeSnapshot>> byId = indexNodesById(nodes);

        List<FieldCheck> fieldChecks = new ArrayList<>();
        String blockerCode = "";
        String blockerDetail = "";

        if (!sandboxMode) {
            TelemetryAuditResult telemetry = auditTelemetryFields(config, layoutVerdict, expectedLayouts, actualLayout, byId);
            fieldChecks.addAll(telemetry.checks);
            blockerCode = telemetry.blockerCode;
            blockerDetail = telemetry.blockerDetail;
        }

        List<SlotDiagnostic> slotDiagnostics = sandboxMode
                ? buildSandboxSlotDiagnostics(nodes, kinds, changedSet)
                : buildConfiguredSlotDiagnostics(config, nodes, byId, kinds, slotPixels, liveMatches, refs, changedSet);

        int activityCount = 0;
        int backgroundCount = 0;
        int controlActivityCount = 0;
        int controlBackgroundCount = 0;
        Set<String> refreshIds = collectRefreshIds(config);

        for (SlotDiagnostic sd : slotDiagnostics) {
            PendingIntentKind k = sd.pendingIntentKind();
            boolean isRefreshSlot = refreshIds.contains(sd.slotKey())
                    || sd.slotKey().toLowerCase(Locale.ROOT).contains("refresh");
            if (k.isForegroundJump()) {
                activityCount++;
                if (!isRefreshSlot) controlActivityCount++;
            } else if (k.isBackgroundDirect()) {
                backgroundCount++;
                if (!isRefreshSlot) controlBackgroundCount++;
            }
        }
        // Also count any additional non-slot clickable nodes inspected on the live View.
        if (slotDiagnostics.isEmpty()) {
            for (PendingIntentKind k : kinds.values()) {
                if (k.isForegroundJump()) activityCount++;
                else if (k.isBackgroundDirect()) backgroundCount++;
            }
        }

        ExecutionModeAdvice advice = deriveExecutionAdvice(
                controlActivityCount, controlBackgroundCount, activityCount, backgroundCount, redirectedToOfficialApp);

        return new DiagnosticReport(
                sandboxMode,
                brandId,
                pkg,
                layoutVerdict,
                expectedLayouts,
                actualLayout,
                blockerCode,
                blockerDetail,
                advice,
                activityCount,
                backgroundCount,
                Collections.unmodifiableList(fieldChecks),
                Collections.unmodifiableList(slotDiagnostics));
    }

    static ExecutionModeAdvice deriveExecutionAdvice(int controlActivityCount,
                                                     int controlBackgroundCount,
                                                     int totalActivityCount,
                                                     int totalBackgroundCount,
                                                     boolean userMarkedRedirect) {
        if (controlActivityCount > 0 && controlBackgroundCount > 0) {
            return ExecutionModeAdvice.MIXED_PER_ACTION;
        }
        if (controlActivityCount > 0) {
            return totalBackgroundCount > 0
                    ? ExecutionModeAdvice.MIXED_PER_ACTION
                    : ExecutionModeAdvice.RECOMMEND_FOREGROUND;
        }
        if (controlBackgroundCount > 0) {
            return userMarkedRedirect
                    ? ExecutionModeAdvice.USER_MARKED_FOREGROUND
                    : ExecutionModeAdvice.RECOMMEND_BACKGROUND;
        }
        if (totalActivityCount > 0 && totalBackgroundCount == 0) {
            return ExecutionModeAdvice.RECOMMEND_FOREGROUND;
        }
        if (userMarkedRedirect) {
            return ExecutionModeAdvice.USER_MARKED_FOREGROUND;
        }
        return ExecutionModeAdvice.MANUAL_VERIFY_REQUIRED;
    }

    private static List<String> collectExpectedLayouts(BrandConfig config) {
        if (config == null) return Collections.emptyList();
        Set<String> set = new LinkedHashSet<>();
        if (config.normalLayout != null && !config.normalLayout.isEmpty()) {
            set.add(config.normalLayout);
        }
        if (config.controls != null && config.controls.alternateLayouts() != null) {
            for (String alt : config.controls.alternateLayouts()) {
                if (alt != null && !alt.isEmpty()) set.add(alt);
            }
        }
        return new ArrayList<>(set);
    }

    private static Set<String> collectRefreshIds(BrandConfig config) {
        if (config == null || config.refreshViews == null) return Collections.emptySet();
        return new LinkedHashSet<>(config.refreshViews);
    }

    private static LayoutVerdict evaluateLayoutVerdict(boolean sandboxMode,
                                                       List<String> expectedLayouts,
                                                       String actualLayout) {
        if (sandboxMode) return LayoutVerdict.UNBOUND_SANDBOX;
        if (actualLayout == null || actualLayout.isEmpty()) return LayoutVerdict.EMPTY_LAYOUT;
        if (expectedLayouts.isEmpty() || expectedLayouts.contains(actualLayout)) {
            return LayoutVerdict.MATCHED;
        }
        return LayoutVerdict.MISMATCH;
    }

    private static Map<String, List<WidgetSnapshotDumper.NodeSnapshot>> indexNodesById(
            List<WidgetSnapshotDumper.NodeSnapshot> nodes) {
        Map<String, List<WidgetSnapshotDumper.NodeSnapshot>> map = new LinkedHashMap<>();
        for (WidgetSnapshotDumper.NodeSnapshot n : nodes) {
            if (n.idEntry() != null && !n.idEntry().isEmpty()) {
                map.computeIfAbsent(n.idEntry(), k -> new ArrayList<>()).add(n);
            }
        }
        return map;
    }

    private record TelemetryAuditResult(String blockerCode, String blockerDetail, List<FieldCheck> checks) {}

    private static TelemetryAuditResult auditTelemetryFields(
            BrandConfig config,
            LayoutVerdict layoutVerdict,
            List<String> expectedLayouts,
            String actualLayout,
            Map<String, List<WidgetSnapshotDumper.NodeSnapshot>> byId) {
        List<FieldCheck> checks = new ArrayList<>();
        String blockerCode = "";
        String blockerDetail = "";

        if (layoutVerdict == LayoutVerdict.EMPTY_LAYOUT) {
            return new TelemetryAuditResult(
                    "layout_unrendered",
                    "小组件尚未完成渲染（rootLayout 为空），请等待刷新或打开官方 App",
                    checks);
        }

        BrandPack pack = config.pack;
        if (pack != null) {
            // 1. Login / No-car gates
            List<String> gateIds = new ArrayList<>();
            if (!pack.login().isEmpty()) gateIds.add(pack.login());
            for (String nc : pack.noCars()) {
                if (!nc.isEmpty() && !gateIds.contains(nc)) gateIds.add(nc);
            }
            if (!gateIds.isEmpty()) {
                WidgetSnapshotDumper.NodeSnapshot visibleGate = firstVisibleNode(byId, gateIds);
                if (visibleGate != null) {
                    checks.add(new FieldCheck("login/noCar门禁", gateIds, visibleGate.idEntry(),
                            "BLOCKING_VISIBLE", "V", nonEmptyText(visibleGate),
                            "登录/无车遮罩层当前处于可见态，阻断车况读取"));
                    blockerCode = "login_or_nocar_overlay";
                    blockerDetail = "命中未登录/未绑车门禁节点 @" + visibleGate.idEntry()
                            + "（请先在官方 App 登录并选定车辆）";
                } else {
                    checks.add(new FieldCheck("login/noCar门禁", gateIds, "", "CLEAR", "G", "", "未触发门禁遮罩"));
                }
            }

            // 2. Owner panel / vehicleContainer / vehicleName
            if (pack.owner() != null) {
                String panelId = pack.owner().panel();
                WidgetSnapshotDumper.NodeSnapshot panelNode = firstVisibleNode(byId, Collections.singletonList(panelId));
                if (panelNode == null) {
                    WidgetSnapshotDumper.NodeSnapshot anyPanel = firstAnyNode(byId, Collections.singletonList(panelId));
                    String vis = anyPanel == null ? "MISSING" : anyPanel.visibility();
                    checks.add(new FieldCheck("车主容器(owner.panel)", Collections.singletonList(panelId),
                            anyPanel == null ? "" : panelId,
                            anyPanel == null ? "MISSING_NODE" : "HIDDEN_NODE", vis, "",
                            "ownerLayout.panel 不可见或缺失"));
                    if (blockerCode.isEmpty()) {
                        blockerCode = "owner_panel_hidden";
                        blockerDetail = "车主面板节点 @" + panelId + (anyPanel == null ? " 在当前布局中不存在" : " 当前隐藏(" + vis + ")");
                    }
                } else {
                    checks.add(new FieldCheck("车主容器(owner.panel)", Collections.singletonList(panelId),
                            panelId, "OK", "V", "", ""));
                }
            } else if (config.controls != null && !config.controls.vehicleContainer().isEmpty()) {
                String vc = config.controls.vehicleContainer();
                WidgetSnapshotDumper.NodeSnapshot vcNode = firstVisibleNode(byId, Collections.singletonList(vc));
                if (vcNode == null) {
                    WidgetSnapshotDumper.NodeSnapshot anyVc = firstAnyNode(byId, Collections.singletonList(vc));
                    String vis = anyVc == null ? "MISSING" : anyVc.visibility();
                    checks.add(new FieldCheck("车控容器(vehicleContainer)", Collections.singletonList(vc),
                            anyVc == null ? "" : vc,
                            anyVc == null ? "MISSING_NODE" : "HIDDEN_NODE", vis, "",
                            "主控车容器不可见或不在当前布局"));
                    if (blockerCode.isEmpty()) {
                        blockerCode = "vehicle_container_hidden";
                        blockerDetail = "车控主容器 @" + vc + (anyVc == null ? " 在当前布局中不存在" : " 当前隐藏(" + vis + ")");
                    }
                } else {
                    checks.add(new FieldCheck("车控容器(vehicleContainer)", Collections.singletonList(vc),
                            vc, "OK", "V", "", ""));
                }
            }

            if (!pack.vehicleName().isEmpty()) {
                FieldCheck vnCheck = checkTextField("车辆名称(vehicleName)",
                        Collections.singletonList(pack.vehicleName()), byId, false);
                checks.add(vnCheck);
                if (blockerCode.isEmpty() && "PLACEHOLDER_VALUE".equals(vnCheck.status())) {
                    blockerCode = "vehicle_name_placeholder";
                    blockerDetail = "车辆名称字段 @" + pack.vehicleName() + " 仍为占位符 \"" + vnCheck.redactedValue() + "\"";
                }
            }

            // 3. Timestamp fields
            if (!pack.times().isEmpty()) {
                FieldCheck timeCheck = checkTimeField(pack.times(), pack.hostObservedTime(), byId);
                checks.add(timeCheck);
                if (blockerCode.isEmpty() && timeCheck.status().startsWith("BLOCKED_")) {
                    blockerCode = timeCheck.status().substring("BLOCKED_".length()).toLowerCase(Locale.ROOT);
                    blockerDetail = "时间字段 " + pack.times() + " 校验未通过：" + timeCheck.hint()
                            + (timeCheck.redactedValue().isEmpty() ? "" : "（脱敏值 \"" + timeCheck.redactedValue() + "\"）");
                }
            } else if (pack.hostObservedTime()) {
                checks.add(new FieldCheck("更新时间(timePolicy)", Collections.emptyList(), "",
                        "HOST_OBSERVED", "-", "", "使用宿主观测时间 (host_observed)，免组件时间戳"));
            }

            // 4. Energy / Mileage / Range fields
            boolean hasAnyValidEnergy = false;
            List<String> configuredEnergyRoles = new ArrayList<>();
            if (!pack.total().isEmpty()) {
                configuredEnergyRoles.add("total(" + pack.total() + ")");
                FieldCheck c = checkNumericOrBarField("综合续航(total)", Collections.singletonList(pack.total()), byId, false);
                checks.add(c);
                if ("OK".equals(c.status())) hasAnyValidEnergy = true;
            }
            if (!pack.electrics().isEmpty()) {
                configuredEnergyRoles.add("electric" + pack.electrics());
                FieldCheck c = checkNumericOrBarField("纯电续航(electric)", pack.electrics(), byId, false);
                checks.add(c);
                if ("OK".equals(c.status())) hasAnyValidEnergy = true;
            }
            if (!pack.batteries().isEmpty()) {
                configuredEnergyRoles.add("battery" + pack.batteries());
                FieldCheck c = checkNumericOrBarField("电量百分比(battery)", pack.batteries(), byId, false);
                checks.add(c);
                if ("OK".equals(c.status())) hasAnyValidEnergy = true;
            }
            if (!pack.electricBars().isEmpty()) {
                configuredEnergyRoles.add("electricBar" + pack.electricBars());
                FieldCheck c = checkNumericOrBarField("电量进度条(electricBar)", pack.electricBars(), byId, true);
                checks.add(c);
                if ("OK".equals(c.status())) hasAnyValidEnergy = true;
            }
            if (!pack.fuels().isEmpty()) {
                configuredEnergyRoles.add("fuel" + pack.fuels());
                FieldCheck c = checkNumericOrBarField("燃油续航(fuel)", pack.fuels(), byId, false);
                checks.add(c);
                if ("OK".equals(c.status())) hasAnyValidEnergy = true;
            }
            if (!pack.fuelPercentFields().isEmpty()) {
                configuredEnergyRoles.add("fuelPercent" + pack.fuelPercentFields());
                FieldCheck c = checkNumericOrBarField("油量百分比(fuelPercent)", pack.fuelPercentFields(), byId, false);
                checks.add(c);
                if ("OK".equals(c.status())) hasAnyValidEnergy = true;
            }
            if (!pack.fuelBars().isEmpty()) {
                configuredEnergyRoles.add("fuelBar" + pack.fuelBars());
                FieldCheck c = checkNumericOrBarField("油量进度条(fuelBar)", pack.fuelBars(), byId, true);
                checks.add(c);
                if ("OK".equals(c.status())) hasAnyValidEnergy = true;
            }
            if (!configuredEnergyRoles.isEmpty() && !hasAnyValidEnergy && blockerCode.isEmpty()) {
                blockerCode = "energy_empty";
                blockerDetail = "所有续航/电量/油量字段均未读到有效数值（已查 " + String.join(", ", configuredEnergyRoles) + "）";
            }
        } else {
            // Built-in brand diagnostics (GALAXY / LYNKCO / GEELY / ZEEKR)
            if (config.time != null && !config.time.isEmpty()) {
                FieldCheck tc = checkTimeField(Collections.singletonList(config.time), false, byId);
                checks.add(tc);
                if (blockerCode.isEmpty() && tc.status().startsWith("BLOCKED_")) {
                    blockerCode = tc.status().substring("BLOCKED_".length()).toLowerCase(Locale.ROOT);
                    blockerDetail = "时间字段 @" + config.time + " 校验未通过：" + tc.hint();
                }
            }
            List<String> builtInEnergy = new ArrayList<>();
            if (config.mileageValue != null && !config.mileageValue.isEmpty()) builtInEnergy.add(config.mileageValue);
            if (config.electric != null && !config.electric.isEmpty()) builtInEnergy.add(config.electric);
            if (config.oil != null && !config.oil.isEmpty()) builtInEnergy.add(config.oil);
            if (!builtInEnergy.isEmpty()) {
                FieldCheck ec = checkNumericOrBarField("续航/能量字段", builtInEnergy, byId, false);
                checks.add(ec);
                if (blockerCode.isEmpty() && !"OK".equals(ec.status())) {
                    blockerCode = "energy_empty";
                    blockerDetail = "内置品牌续航/电量字段未读到有效数值 " + builtInEnergy;
                }
            }
        }

        if (layoutVerdict == LayoutVerdict.MISMATCH && blockerCode.isEmpty()) {
            blockerCode = "layout_mismatch_warning";
            blockerDetail = "根布局名变更为 " + actualLayout + "（期望 " + String.join("/", expectedLayouts)
                    + "），但核心字段仍可命中；建议在 schema 3 additionalLayouts 中补充该布局名";
        } else if (layoutVerdict == LayoutVerdict.MISMATCH) {
            blockerCode = "layout_mismatch:" + blockerCode;
            blockerDetail = "根布局不匹配（期望 " + String.join("/", expectedLayouts)
                    + "，实际 " + actualLayout + "）导致字段缺失 -> " + blockerDetail;
        } else if (blockerCode.isEmpty()) {
            blockerCode = "OK";
            blockerDetail = "车况字段与布局契约全部正常命中";
        }

        return new TelemetryAuditResult(blockerCode, blockerDetail, checks);
    }

    private static FieldCheck checkTextField(String role,
                                             List<String> ids,
                                             Map<String, List<WidgetSnapshotDumper.NodeSnapshot>> byId,
                                             boolean requiredNumeric) {
        WidgetSnapshotDumper.NodeSnapshot visible = firstVisibleNode(byId, ids);
        if (visible == null) {
            WidgetSnapshotDumper.NodeSnapshot any = firstAnyNode(byId, ids);
            if (any == null) {
                return new FieldCheck(role, ids, "", "MISSING_NODE", "MISSING", "", "当前布局树无此资源 ID");
            }
            return new FieldCheck(role, ids, any.idEntry(), "HIDDEN_NODE", any.visibility(),
                    nonEmptyText(any), "节点存在但处于隐藏态");
        }
        String val = nonEmptyText(visible);
        if (val.isEmpty()) {
            return new FieldCheck(role, ids, visible.idEntry(), "EMPTY_TEXT", "V", "", "节点可见但文本为空");
        }
        if (BrandPack.isDashPlaceholder(val)) {
            return new FieldCheck(role, ids, visible.idEntry(), "PLACEHOLDER_VALUE", "V", val, "显示占位横线(--)");
        }
        if (requiredNumeric && !containsNumericRedactionToken(val)) {
            return new FieldCheck(role, ids, visible.idEntry(), "NON_NUMERIC", "V", val, "未检测到数字 token");
        }
        return new FieldCheck(role, ids, visible.idEntry(), "OK", "V", val, "");
    }

    private static FieldCheck checkTimeField(List<String> ids,
                                             boolean hostObservedTime,
                                             Map<String, List<WidgetSnapshotDumper.NodeSnapshot>> byId) {
        WidgetSnapshotDumper.NodeSnapshot visible = firstVisibleNode(byId, ids);
        if (visible == null) {
            WidgetSnapshotDumper.NodeSnapshot any = firstAnyNode(byId, ids);
            String status = hostObservedTime ? "HOST_OBSERVED_FALLBACK" : "BLOCKED_TIME_EMPTY";
            String hint = any == null
                    ? (hostObservedTime ? "无时间节点，已由 host_observed 兜底" : "当前布局树未找到时间节点")
                    : (hostObservedTime ? "时间节点隐藏，已由 host_observed 兜底" : "时间节点处于隐藏态(" + any.visibility() + ")");
            return new FieldCheck("更新时间(time)", ids, any == null ? "" : any.idEntry(),
                    status, any == null ? "MISSING" : any.visibility(),
                    any == null ? "" : nonEmptyText(any), hint);
        }
        String val = nonEmptyText(visible);
        if (val.isEmpty()) {
            return new FieldCheck("更新时间(time)", ids, visible.idEntry(),
                    hostObservedTime ? "HOST_OBSERVED_FALLBACK" : "BLOCKED_TIME_EMPTY",
                    "V", "", hostObservedTime ? "时间为空，由 host_observed 兜底" : "时间节点文本为空");
        }
        if (WidgetTree.isTimeLoadingText(val)) {
            return new FieldCheck("更新时间(time)", ids, visible.idEntry(),
                    "BLOCKED_WIDGET_LOADING", "V", val, "组件正处于刷新/加载过渡态");
        }
        if (WidgetTree.isTransientTimeTipText(val)) {
            return new FieldCheck("更新时间(time)", ids, visible.idEntry(),
                    "TRANSIENT_TIP", "V", val, "组件正显示临时指令反馈提示");
        }
        if (!looksLikeRedactedTimestamp(val)) {
            return new FieldCheck("更新时间(time)", ids, visible.idEntry(),
                    hostObservedTime ? "HOST_OBSERVED_FALLBACK" : "BLOCKED_TIME_UNPARSED",
                    "V", val, "文本不含可识别的时钟(<HH:MM>)、日期或相对时间词（可在 schema 3 配置 timeExtractRegex 或 host_observed）");
        }
        return new FieldCheck("更新时间(time)", ids, visible.idEntry(), "OK", "V", val, "");
    }

    private static FieldCheck checkNumericOrBarField(String role,
                                                     List<String> ids,
                                                     Map<String, List<WidgetSnapshotDumper.NodeSnapshot>> byId,
                                                     boolean progressBar) {
        WidgetSnapshotDumper.NodeSnapshot visible = firstVisibleNode(byId, ids);
        if (visible == null) {
            WidgetSnapshotDumper.NodeSnapshot any = firstAnyNode(byId, ids);
            return new FieldCheck(role, ids, any == null ? "" : any.idEntry(),
                    any == null ? "MISSING_NODE" : "HIDDEN_NODE",
                    any == null ? "MISSING" : any.visibility(),
                    any == null ? "" : nonEmptyText(any),
                    any == null ? "当前布局树未找到该节点" : "节点当前隐藏");
        }
        if (progressBar) {
            WidgetSnapshotDumper.ProgressReading pr = visible.progress();
            if (pr == null) {
                return new FieldCheck(role, ids, visible.idEntry(), "NOT_PROGRESS_BAR", "V", "", "节点非 ProgressBar");
            }
            int span = pr.max() - pr.min();
            int pct = span > 0 ? Math.round((pr.progress() - pr.min()) * 100f / span) : 0;
            String val = pct + "% (" + pr.progress() + "/" + pr.max() + ")";
            if (pr.indeterminate()) {
                return new FieldCheck(role, ids, visible.idEntry(), "INDETERMINATE", "V", val, "进度条处于不确定加载态");
            }
            return new FieldCheck(role, ids, visible.idEntry(), "OK", "V", val, "");
        }
        return checkTextField(role, ids, byId, true);
    }

    private static boolean containsNumericRedactionToken(String redacted) {
        if (redacted == null || redacted.isEmpty()) return false;
        return redacted.contains("<NUM:") || redacted.contains("<DEC:");
    }

    private static boolean looksLikeRedactedTimestamp(String redacted) {
        if (redacted == null || redacted.isEmpty()) return false;
        if (redacted.contains("<HH:MM>") || redacted.contains("<HH:MM:SS>")
                || redacted.contains("<DATE>") || redacted.contains("<MM-DD>")) {
            return true;
        }
        String lower = redacted.toLowerCase(Locale.ROOT);
        if (lower.contains("刚刚") || lower.contains("just now") || lower.contains("昨天") || lower.contains("yesterday")) {
            return true;
        }
        return containsNumericRedactionToken(redacted)
                && (lower.contains("分钟") || lower.contains("小时") || lower.contains("天前")
                        || lower.contains("天未") || lower.contains("min") || lower.contains("hr")
                        || lower.contains("hour") || lower.contains("day"));
    }

    private static List<SlotDiagnostic> buildConfiguredSlotDiagnostics(
            BrandConfig config,
            List<WidgetSnapshotDumper.NodeSnapshot> allNodes,
            Map<String, List<WidgetSnapshotDumper.NodeSnapshot>> byId,
            Map<String, PendingIntentKind> kinds,
            Map<String, int[]> slotPixels,
            Map<String, String> liveMatches,
            Map<String, ReferenceIconSample> refs,
            Set<String> changedSet) {
        List<SlotDiagnostic> out = new ArrayList<>();
        if (config.slotModels == null || config.slotModels.isEmpty()) {
            return buildSandboxSlotDiagnostics(allNodes, kinds, changedSet);
        }
        for (BrandConfig.Slot slot : config.slotModels) {
            String slotKey = slot.slotKey();
            String containerId = slot.isCollectionItem() ? slot.collection() : slot.container();
            WidgetSnapshotDumper.NodeSnapshot containerNode = firstVisibleNode(byId, Collections.singletonList(containerId));
            if (containerNode == null) {
                containerNode = firstAnyNode(byId, Collections.singletonList(containerId));
            }
            if (containerNode == null) {
                out.add(new SlotDiagnostic(
                        slotKey, "", slot.icon(), "MISSING",
                        PendingIntentKind.NONE, "", "", "", false, null,
                        "当前布局未找到槽位容器 @" + containerId));
                continue;
            }

            String containerPrefix = containerNode.path();
            WidgetSnapshotDumper.NodeSnapshot iconNode = findDescendantById(allNodes, containerPrefix, slot.icon());
            if (iconNode == null && slot.activeIcon() != null && !slot.activeIcon().isEmpty()) {
                iconNode = findDescendantById(allNodes, containerPrefix, slot.activeIcon());
            }
            if (iconNode == null) {
                iconNode = firstDescendantWithIcon(allNodes, containerPrefix);
            }

            WidgetSnapshotDumper.NodeSnapshot labelNode = (slot.labelView() != null && !slot.labelView().isEmpty())
                    ? findDescendantById(allNodes, containerPrefix, slot.labelView())
                    : firstDescendantWithText(allNodes, containerPrefix);

            boolean visible = "V".equals(containerNode.visibility());
            WidgetSnapshotDumper.NodeSnapshot clickTarget = findClickableInSubtree(allNodes, containerPrefix, containerNode);
            boolean clickable = clickTarget != null && clickTarget.clickable();
            String containerStatus = !visible
                    ? ("HIDDEN(" + containerNode.visibility() + ")")
                    : (clickable ? "VISIBLE_CLICKABLE" : "VISIBLE_NOT_CLICKABLE");

            PendingIntentKind piKind = resolveNodePendingIntentKind(clickTarget != null ? clickTarget : containerNode, kinds);
            String label = labelNode != null ? nonEmptyText(labelNode) : nonEmptyText(containerNode);
            String digest16 = (iconNode != null && iconNode.icon() != null) ? iconNode.icon().digest16() : "";
            int[] samplePixels = resolveSamplePixels(slotKey, iconNode, slotPixels);

            String matchedAction = liveMatches.getOrDefault(slotKey, "");
            if (matchedAction.isEmpty() && config.controls != null) {
                matchedAction = tryMatchTextOrDigestOffline(config, label, digest16);
            }

            NearestIconHint nearest = computeNearestReferenceIcon(digest16, samplePixels, refs);
            if (matchedAction.isEmpty() && nearest != null && nearest.action() != null
                    && Double.isFinite(nearest.pixelL1()) && nearest.pixelL1() <= ICON_PIXEL_MATCH_THRESHOLD_L1) {
                matchedAction = nearest.action().id + " (像素L1命中)";
            }

            boolean changed = changedSet.contains(slotKey)
                    || changedSet.contains(containerId)
                    || (iconNode != null && (changedSet.contains(iconNode.idEntry()) || changedSet.contains(iconNode.path())))
                    || (labelNode != null && (changedSet.contains(labelNode.idEntry()) || changedSet.contains(labelNode.path())));

            String diagnosis = describeConfiguredSlotDiagnosis(visible, clickable, matchedAction, digest16, label, nearest);
            out.add(new SlotDiagnostic(
                    slotKey,
                    containerNode.path(),
                    iconNode != null && !iconNode.idEntry().isEmpty() ? iconNode.idEntry() : slot.icon(),
                    containerStatus,
                    piKind,
                    label,
                    digest16,
                    matchedAction,
                    changed,
                    nearest,
                    diagnosis));
        }
        return out;
    }

    private static String describeConfiguredSlotDiagnosis(boolean visible,
                                                          boolean clickable,
                                                          String matchedAction,
                                                          String digest16,
                                                          String label,
                                                          NearestIconHint nearest) {
        if (!visible) return "槽位容器当前隐藏，不参与车控绑定";
        if (!clickable) return "槽位容器及子节点均无点击监听器（可能未激活或被禁用）";
        if (!matchedAction.isEmpty()) return "动作匹配正常";
        if (digest16.isEmpty() && label.isEmpty()) {
            return "未采样到 48x48 图标且无文字标签（检查图标节点 ID 或大图过滤规则）";
        }
        if (nearest != null) {
            if (Double.isFinite(nearest.pixelL1()) && nearest.pixelL1() > ICON_PIXEL_MATCH_THRESHOLD_L1) {
                return String.format(Locale.ROOT,
                        "图标像素距离超阈值（最近邻 %s L1=%.1f > %.1f，可能深浅色反转或官方换了新图标）",
                        nearest.refName(), nearest.pixelL1(), ICON_PIXEL_MATCH_THRESHOLD_L1);
            }
            if (nearest.alphaHamming() > 24 || nearest.dhashHamming() > 10) {
                return "digest16 指纹未命中（最近邻 " + nearest.refName()
                        + " alpha汉明=" + nearest.alphaHamming() + ", dHash汉明=" + nearest.dhashHamming() + "）";
            }
        }
        return "未匹配到已声明的图标或文字规则";
    }

    private static List<SlotDiagnostic> buildSandboxSlotDiagnostics(
            List<WidgetSnapshotDumper.NodeSnapshot> allNodes,
            Map<String, PendingIntentKind> kinds,
            Set<String> changedSet) {
        List<SlotDiagnostic> out = new ArrayList<>();
        for (WidgetSnapshotDumper.NodeSnapshot node : allNodes) {
            if (!"V".equals(node.visibility()) || !node.clickable()) continue;
            if ("0".equals(node.path()) && hasChildVisibleClickable(allNodes)) {
                // Skip root background card jump when real child action slots exist.
                continue;
            }
            WidgetSnapshotDumper.NodeSnapshot iconNode = node.icon() != null
                    ? node : firstDescendantWithIcon(allNodes, node.path());
            WidgetSnapshotDumper.NodeSnapshot textNode = !nonEmptyText(node).isEmpty()
                    ? node : firstDescendantWithText(allNodes, node.path());

            String slotKey = !node.idEntry().isEmpty() ? node.idEntry() : ("path:" + node.path());
            String iconId = iconNode != null ? iconNode.idEntry() : "";
            String digest16 = (iconNode != null && iconNode.icon() != null) ? iconNode.icon().digest16() : "";
            String label = textNode != null ? nonEmptyText(textNode) : "";
            PendingIntentKind piKind = resolveNodePendingIntentKind(node, kinds);
            String inferred = inferSandboxCandidateAction(slotKey, iconId, label);
            boolean changed = isSubtreeChanged(allNodes, node.path(), changedSet);
            String note = piKind.isForegroundJump()
                    ? "点击触发官方 App 前台 Activity"
                    : (piKind.isBackgroundDirect() ? "点击发送后台 Broadcast/Service" : "实点一次可验证前后台并采集状态切换帧");

            out.add(new SlotDiagnostic(
                    slotKey,
                    node.path(),
                    iconId,
                    "VISIBLE_CLICKABLE",
                    piKind,
                    label,
                    digest16,
                    inferred,
                    changed,
                    null,
                    note));
        }
        return out;
    }

    private static boolean hasChildVisibleClickable(List<WidgetSnapshotDumper.NodeSnapshot> allNodes) {
        for (WidgetSnapshotDumper.NodeSnapshot n : allNodes) {
            if (!"0".equals(n.path()) && "V".equals(n.visibility()) && n.clickable()) return true;
        }
        return false;
    }

    private static boolean isSubtreeChanged(List<WidgetSnapshotDumper.NodeSnapshot> allNodes,
                                            String rootPath,
                                            Set<String> changedSet) {
        if (changedSet.isEmpty()) return false;
        for (WidgetSnapshotDumper.NodeSnapshot n : allNodes) {
            if (isSameOrDescendantPath(n.path(), rootPath)) {
                if (changedSet.contains(n.path()) || (!n.idEntry().isEmpty() && changedSet.contains(n.idEntry()))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String inferSandboxCandidateAction(String slotKey, String iconId, String redactedLabel) {
        String combined = ((slotKey == null ? "" : slotKey) + " "
                + (iconId == null ? "" : iconId) + " "
                + (redactedLabel == null ? "" : redactedLabel)).toLowerCase(Locale.ROOT);
        if (combined.contains("refresh") || combined.contains("刷新") || combined.contains("update_btn")) {
            return "refresh(候选)";
        }
        if (combined.contains("unlock") || combined.contains("解锁") || combined.contains("开锁")) {
            return "unlock/lock(候选)";
        }
        if (combined.contains("lock") || combined.contains("车锁") || combined.contains("闭锁")
                || combined.contains("上锁") || combined.contains("设防") || combined.contains("撤防")) {
            return "lock(候选)";
        }
        if (combined.contains("climate") || combined.contains("air") || combined.contains("空调")
                || combined.contains("ac_")) {
            return "climate(候选)";
        }
        if (combined.contains("trunk") || combined.contains("tailgate") || combined.contains("后备箱")
                || combined.contains("尾门") || combined.contains("座桶")) {
            return "trunk(候选)";
        }
        if (combined.contains("find") || combined.contains("horn") || combined.contains("flash")
                || combined.contains("寻车") || combined.contains("鸣笛") || combined.contains("闪灯")) {
            return "find(候选)";
        }
        if (combined.contains("window") || combined.contains("车窗") || combined.contains("通风")) {
            return "window(候选)";
        }
        return "";
    }

    private static String tryMatchTextOrDigestOffline(BrandConfig config, String redactedLabel, String digest16) {
        if (config == null || config.controls == null) return "";
        if (digest16 != null && !digest16.isEmpty() && config.controls.icons() != null) {
            for (Map.Entry<String, WidgetIcons.Match> e : config.controls.icons().entrySet()) {
                String key = e.getKey();
                if (key.startsWith("digest16:")) {
                    String refDigest = key.substring("digest16:".length());
                    if (refDigest.equalsIgnoreCase(digest16)) {
                        return formatMatchLabel(e.getValue());
                    }
                }
            }
        }
        if (redactedLabel != null && !redactedLabel.isEmpty()) {
            if (config.controls.textMatches() != null) {
                WidgetIcons.Match tm = config.controls.textMatches().get(redactedLabel);
                if (tm != null) return formatMatchLabel(tm);
            }
            if (config.controls.labels() != null) {
                CarAction act = config.controls.labels().get(redactedLabel);
                if (act != null) return act.id;
            }
        }
        return "";
    }

    static String formatMatchLabel(WidgetIcons.Match match) {
        if (match == null || match.action() == null) return "";
        StringBuilder sb = new StringBuilder(match.action().id);
        if (match.lockState() != null && !match.lockState().isEmpty()) {
            sb.append('[').append(match.lockState()).append(']');
        }
        if (match.direction() != null) {
            sb.append(':').append(match.direction().id);
        }
        return sb.toString();
    }

    static NearestIconHint computeNearestReferenceIcon(String sampleDigest16,
                                                       int[] samplePixels48,
                                                       Map<String, ReferenceIconSample> refs) {
        if (refs == null || refs.isEmpty()) return null;
        if ((sampleDigest16 == null || sampleDigest16.isEmpty())
                && (samplePixels48 == null || samplePixels48.length != ICON_SIZE * ICON_SIZE)) {
            return null;
        }
        ReferenceIconSample best = null;
        double bestL1 = Double.POSITIVE_INFINITY;
        int bestAlpha = -1;
        int bestDhash = -1;
        int bestCombinedHamming = Integer.MAX_VALUE;

        for (ReferenceIconSample ref : refs.values()) {
            double l1 = (samplePixels48 != null && ref.pixels48() != null
                    && samplePixels48.length == ref.pixels48().length)
                    ? WidgetIcons.premultipliedL1Average(samplePixels48, ref.pixels48())
                    : Double.POSITIVE_INFINITY;
            int alphaDist = -1;
            int dhashDist = -1;
            if (isValidDigest16(sampleDigest16) && isValidDigest16(ref.digest16())) {
                alphaDist = hexHammingDistance(sampleDigest16.substring(0, 64), ref.digest16().substring(0, 64));
                dhashDist = hexHammingDistance(sampleDigest16.substring(65), ref.digest16().substring(65));
            }
            int combinedHamming = (alphaDist >= 0 && dhashDist >= 0) ? (alphaDist + dhashDist * 2) : Integer.MAX_VALUE;

            boolean better;
            if (Double.isFinite(l1) && Double.isFinite(bestL1)) {
                better = l1 < bestL1;
            } else if (Double.isFinite(l1)) {
                better = true;
            } else if (Double.isFinite(bestL1)) {
                better = false;
            } else {
                better = combinedHamming < bestCombinedHamming;
            }

            if (better || best == null) {
                best = ref;
                bestL1 = l1;
                bestAlpha = alphaDist;
                bestDhash = dhashDist;
                bestCombinedHamming = combinedHamming;
            }
        }
        if (best == null) return null;
        return new NearestIconHint(best.name(), best.action(), bestL1, bestAlpha, bestDhash);
    }

    static boolean isValidDigest16(String digest16) {
        return digest16 != null && digest16.length() == 81 && digest16.charAt(64) == ':';
    }

    static int hexHammingDistance(String hexA, String hexB) {
        if (hexA == null || hexB == null || hexA.length() != hexB.length()) return -1;
        int dist = 0;
        for (int i = 0; i < hexA.length(); i++) {
            int a = Character.digit(hexA.charAt(i), 16);
            int b = Character.digit(hexB.charAt(i), 16);
            if (a < 0 || b < 0) return -1;
            dist += Integer.bitCount(a ^ b);
        }
        return dist;
    }

    private static int[] resolveSamplePixels(String slotKey,
                                             WidgetSnapshotDumper.NodeSnapshot iconNode,
                                             Map<String, int[]> slotPixels) {
        if (slotPixels.containsKey(slotKey)) return slotPixels.get(slotKey);
        if (iconNode != null) {
            if (!iconNode.idEntry().isEmpty() && slotPixels.containsKey(iconNode.idEntry())) {
                return slotPixels.get(iconNode.idEntry());
            }
            if (slotPixels.containsKey("path:" + iconNode.path())) {
                return slotPixels.get("path:" + iconNode.path());
            }
        }
        return null;
    }

    private static PendingIntentKind resolveNodePendingIntentKind(WidgetSnapshotDumper.NodeSnapshot node,
                                                                  Map<String, PendingIntentKind> kinds) {
        if (node == null) return PendingIntentKind.NONE;
        PendingIntentKind byPath = kinds.get("path:" + node.path());
        if (byPath != null && byPath != PendingIntentKind.UNKNOWN) return byPath;
        if (!node.idEntry().isEmpty()) {
            PendingIntentKind byId = kinds.get(node.idEntry());
            if (byId != null && byId != PendingIntentKind.UNKNOWN) return byId;
        }
        return node.clickable() ? PendingIntentKind.CALLBACK_ONLY : PendingIntentKind.NONE;
    }

    private static WidgetSnapshotDumper.NodeSnapshot firstVisibleNode(
            Map<String, List<WidgetSnapshotDumper.NodeSnapshot>> byId, List<String> ids) {
        for (String id : ids) {
            if (id == null || id.isEmpty()) continue;
            List<WidgetSnapshotDumper.NodeSnapshot> list = byId.get(id);
            if (list == null) continue;
            for (WidgetSnapshotDumper.NodeSnapshot n : list) {
                if ("V".equals(n.visibility())) return n;
            }
        }
        return null;
    }

    private static WidgetSnapshotDumper.NodeSnapshot firstAnyNode(
            Map<String, List<WidgetSnapshotDumper.NodeSnapshot>> byId, List<String> ids) {
        for (String id : ids) {
            if (id == null || id.isEmpty()) continue;
            List<WidgetSnapshotDumper.NodeSnapshot> list = byId.get(id);
            if (list != null && !list.isEmpty()) return list.get(0);
        }
        return null;
    }

    private static WidgetSnapshotDumper.NodeSnapshot findDescendantById(
            List<WidgetSnapshotDumper.NodeSnapshot> allNodes, String rootPath, String targetId) {
        if (targetId == null || targetId.isEmpty()) return null;
        WidgetSnapshotDumper.NodeSnapshot fallbackHidden = null;
        for (WidgetSnapshotDumper.NodeSnapshot n : allNodes) {
            if (targetId.equals(n.idEntry()) && isSameOrDescendantPath(n.path(), rootPath)) {
                if ("V".equals(n.visibility())) return n;
                if (fallbackHidden == null) fallbackHidden = n;
            }
        }
        return fallbackHidden;
    }

    private static WidgetSnapshotDumper.NodeSnapshot firstDescendantWithIcon(
            List<WidgetSnapshotDumper.NodeSnapshot> allNodes, String rootPath) {
        for (WidgetSnapshotDumper.NodeSnapshot n : allNodes) {
            if ("V".equals(n.visibility()) && n.icon() != null && isSameOrDescendantPath(n.path(), rootPath)) {
                return n;
            }
        }
        return null;
    }

    private static WidgetSnapshotDumper.NodeSnapshot firstDescendantWithText(
            List<WidgetSnapshotDumper.NodeSnapshot> allNodes, String rootPath) {
        for (WidgetSnapshotDumper.NodeSnapshot n : allNodes) {
            if ("V".equals(n.visibility()) && !nonEmptyText(n).isEmpty()
                    && isSameOrDescendantPath(n.path(), rootPath)) {
                return n;
            }
        }
        return null;
    }

    private static WidgetSnapshotDumper.NodeSnapshot findClickableInSubtree(
            List<WidgetSnapshotDumper.NodeSnapshot> allNodes,
            String rootPath,
            WidgetSnapshotDumper.NodeSnapshot rootNode) {
        if (rootNode != null && "V".equals(rootNode.visibility()) && rootNode.clickable()) {
            return rootNode;
        }
        for (WidgetSnapshotDumper.NodeSnapshot n : allNodes) {
            if ("V".equals(n.visibility()) && n.clickable() && isSameOrDescendantPath(n.path(), rootPath)) {
                return n;
            }
        }
        return rootNode;
    }

    private static boolean isSameOrDescendantPath(String candidatePath, String rootPath) {
        if (candidatePath == null || rootPath == null) return false;
        return candidatePath.equals(rootPath) || candidatePath.startsWith(rootPath + "/");
    }

    private static String nonEmptyText(WidgetSnapshotDumper.NodeSnapshot node) {
        if (node == null) return "";
        if (node.maskedText() != null && !node.maskedText().isEmpty()) return node.maskedText();
        return node.maskedDesc() == null ? "" : node.maskedDesc();
    }

    private static Set<String> collectMultiFrameChangedNodeIds(WidgetSnapshotDumper.Session session) {
        if (session == null || session.frameA() == null || session.frameB() == null) {
            return Collections.emptySet();
        }
        Set<String> out = new LinkedHashSet<>();
        collectDiffTokens(WidgetSnapshotDumper.computeDiff(session.frameA(), session.frameB()), out);
        if (session.frameC() != null) {
            collectDiffTokens(WidgetSnapshotDumper.computeDiff(session.frameB(), session.frameC()), out);
        }
        return out;
    }

    private static void collectDiffTokens(WidgetSnapshotDumper.DiffSummary diff, Set<String> out) {
        if (diff == null) return;
        List<List<String>> groups = new ArrayList<>(4);
        groups.add(diff.iconChanged());
        groups.add(diff.valueChanged());
        groups.add(diff.visibilityChanged());
        groups.add(diff.clickableChanged());
        for (List<String> list : groups) {
            if (list == null) continue;
            for (String entry : list) {
                if (entry == null || entry.isEmpty()) continue;
                int colon = entry.indexOf(':');
                String head = colon >= 0 ? entry.substring(0, colon).trim() : entry.trim();
                int parenOpen = head.indexOf('(');
                int parenClose = head.indexOf(')', parenOpen + 1);
                if (parenOpen > 0 && parenClose > parenOpen + 1) {
                    out.add(head.substring(0, parenOpen));
                    out.add(head.substring(parenOpen + 1, parenClose));
                } else {
                    out.add(head);
                }
            }
        }
    }

    /**
     * Walks a live hosted widget {@link View} root and maps both {@code "path:<treePath>"} and
     * {@code "<idEntry>"} to the reflected {@link PendingIntentKind} of each clickable node.
     */
    static Map<String, PendingIntentKind> inspectLiveViewPendingIntents(View hostView) {
        if (hostView == null) return Collections.emptyMap();
        View targetRoot = hostView;
        if (hostView instanceof android.appwidget.AppWidgetHostView group && group.getChildCount() == 1) {
            targetRoot = group.getChildAt(0);
        }
        Map<String, PendingIntentKind> out = new LinkedHashMap<>();
        walkLivePendingIntents(targetRoot, "0", 0, out);
        return out;
    }

    private static void walkLivePendingIntents(View view, String path, int depth,
                                               Map<String, PendingIntentKind> out) {
        if (view == null || depth > WidgetSnapshotDumper.MAX_DEPTH || out.size() >= WidgetSnapshotDumper.MAX_NODES * 2) {
            return;
        }
        if (view.isClickable() && view.hasOnClickListeners()) {
            PendingIntentKind kind = inspectViewPendingIntentKind(view);
            out.put("path:" + path, kind);
            String idEntry = safeResourceEntryName(view);
            if (!idEntry.isEmpty() && !out.containsKey(idEntry)) {
                out.put(idEntry, kind);
            }
        }
        if (view instanceof ViewGroup group) {
            int count = group.getChildCount();
            for (int i = 0; i < count; i++) {
                walkLivePendingIntents(group.getChildAt(i), path + "/" + i, depth + 1, out);
            }
        }
    }

    static PendingIntentKind inspectViewPendingIntentKind(View view) {
        if (view == null || !view.hasOnClickListeners()) return PendingIntentKind.NONE;
        Object listener = extractOnClickListener(view);
        if (listener == null) return PendingIntentKind.CALLBACK_ONLY;
        PendingIntent pi = extractPendingIntentFromListener(listener);
        if (pi == null) return PendingIntentKind.CALLBACK_ONLY;
        return classifyPendingIntent(pi);
    }

    static PendingIntentKind classifyPendingIntent(PendingIntent pi) {
        if (pi == null) return PendingIntentKind.NONE;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (pi.isActivity()) return PendingIntentKind.ACTIVITY;
            if (pi.isBroadcast()) return PendingIntentKind.BROADCAST;
            if (pi.isForegroundService()) return PendingIntentKind.FOREGROUND_SERVICE;
            if (pi.isService()) return PendingIntentKind.SERVICE;
        }
        return PendingIntentKind.CALLBACK_ONLY;
    }

    private static Object extractOnClickListener(View view) {
        try {
            Field listenerInfoField = findFieldInHierarchy(View.class, "mListenerInfo");
            if (listenerInfoField == null) return null;
            listenerInfoField.setAccessible(true);
            Object listenerInfo = listenerInfoField.get(view);
            if (listenerInfo == null) return null;
            Field onClickField = findFieldInHierarchy(listenerInfo.getClass(), "mOnClickListener");
            if (onClickField == null) return null;
            onClickField.setAccessible(true);
            return onClickField.get(listenerInfo);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * Reflectively extracts a {@link PendingIntent} from Android's {@code RemoteViews} click
     * listener wrappers (e.g. {@code RemoteResponse.mPendingIntent} inside lambda/inner listener,
     * or direct {@code PendingIntent} fields up to depth 2). Package-visible for pure Java 8 tests.
     */
    static PendingIntent extractPendingIntentFromListener(Object listener) {
        return extractPendingIntentReflective(listener, 0);
    }

    private static PendingIntent extractPendingIntentReflective(Object target, int depth) {
        if (target == null || depth > 2) return null;
        if (target instanceof PendingIntent pi) return pi;
        Class<?> cls = target.getClass();
        String clsName = cls.getName();
        if (clsName.startsWith("java.") || clsName.startsWith("javax.")) return null;

        List<Object> nestedCandidates = new ArrayList<>(4);
        for (Class<?> cur = cls; cur != null && cur != Object.class; cur = cur.getSuperclass()) {
            Field[] fields;
            try {
                fields = cur.getDeclaredFields();
            } catch (Throwable ignored) {
                continue;
            }
            for (Field f : fields) {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
                try {
                    f.setAccessible(true);
                    Object val = f.get(target);
                    if (val == null) continue;
                    if (val instanceof PendingIntent pi) return pi;
                    String fName = f.getName().toLowerCase(Locale.ROOT);
                    String vType = val.getClass().getName();
                    if (fName.contains("response") || fName.contains("pending") || fName.contains("action")
                            || fName.startsWith("arg$") || fName.startsWith("f$")
                            || vType.contains("RemoteViews") || vType.contains("RemoteResponse")) {
                        nestedCandidates.add(val);
                    }
                } catch (Throwable ignored) {
                    // Restricted hidden field on certain OEM builds; fall through gracefully.
                }
            }
        }
        for (Object nested : nestedCandidates) {
            PendingIntent found = extractPendingIntentReflective(nested, depth + 1);
            if (found != null) return found;
        }
        return null;
    }

    private static Field findFieldInHierarchy(Class<?> startClass, String fieldName) {
        for (Class<?> cur = startClass; cur != null && cur != Object.class; cur = cur.getSuperclass()) {
            try {
                return cur.getDeclaredField(fieldName);
            } catch (NoSuchFieldException ignored) {
                // Walk superclass.
            }
        }
        return null;
    }

    private static String safeResourceEntryName(View view) {
        int id = view.getId();
        if (id == View.NO_ID || id == 0) return "";
        try {
            Resources res = view.getResources();
            return res == null ? "" : res.getResourceEntryName(id);
        } catch (Resources.NotFoundException ignored) {
            return "";
        }
    }

    private static void collectLiveSlotMatchesAndPixels(Context context,
                                                        BrandConfig config,
                                                        View hostView,
                                                        Map<String, int[]> outPixels,
                                                        Map<String, String> outMatches) {
        View targetRoot = hostView;
        if (hostView instanceof android.appwidget.AppWidgetHostView group && group.getChildCount() == 1) {
            targetRoot = group.getChildAt(0);
        }
        if (!(targetRoot instanceof ViewGroup rootGroup)) return;
        String version = resolveInstalledVersionKey(context, config.packageName);
        try {
            WidgetIcons icons = new WidgetIcons(config);
            WidgetTree tree = new WidgetTree(config);
            List<WidgetTree.Button> buttons = tree.buttons(rootGroup, version, true, icons);
            for (WidgetTree.Button b : buttons) {
                if (b.match() != null && b.match().action() != null) {
                    outMatches.put(b.slot(), formatMatchLabel(b.match()));
                }
                if (b.iconView() instanceof ImageView iv && iv.getDrawable() != null) {
                    int[] px = renderDrawablePixels48(iv.getDrawable());
                    if (px != null) {
                        outPixels.put(b.slot(), px);
                    }
                }
            }
        } catch (RuntimeException ignored) {
            // Best-effort live scan.
        }
    }

    private static String resolveInstalledVersionKey(Context context, String packageName) {
        if (context == null || packageName == null || packageName.isEmpty()) return "0";
        try {
            return String.valueOf(context.getPackageManager().getPackageInfo(packageName, 0).getLongVersionCode());
        } catch (PackageManager.NameNotFoundException ignored) {
            return "0";
        }
    }

    @SuppressLint("DiscouragedApi")
    private static Map<String, ReferenceIconSample> loadReferenceIconsFromPackage(Context context,
                                                                                  BrandConfig config) {
        if (context == null || config == null || config.packageName == null || config.packageName.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, WidgetIcons.Match> configuredMap = new LinkedHashMap<>();
        if (config.ownerButtons != null && config.ownerButtons.icons() != null) {
            configuredMap.putAll(config.ownerButtons.icons());
        } else if (config.controls != null && config.controls.icons() != null) {
            configuredMap.putAll(config.controls.icons());
        }
        if (configuredMap.isEmpty()) return Collections.emptyMap();

        Resources targetRes = null;
        try {
            targetRes = context.getPackageManager().getResourcesForApplication(config.packageName);
        } catch (PackageManager.NameNotFoundException ignored) {
            // Target app may not be installed when inspecting an offline pack.
        }

        String prefix = config.iconPrefix == null ? "" : config.iconPrefix;
        Map<String, ReferenceIconSample> out = new LinkedHashMap<>();
        for (Map.Entry<String, WidgetIcons.Match> entry : configuredMap.entrySet()) {
            String rawName = entry.getKey();
            WidgetIcons.Match match = entry.getValue();
            if (rawName.startsWith("digest16:")) {
                String d16 = rawName.substring("digest16:".length());
                out.put(rawName, new ReferenceIconSample(
                        rawName, match.action(), match.lockState(), match.direction(), d16, null));
                continue;
            }
            if (targetRes == null) continue;
            int id = 0;
            if (!prefix.isEmpty()) {
                id = targetRes.getIdentifier(prefix + rawName, "mipmap", config.packageName);
                if (id == 0) id = targetRes.getIdentifier(prefix + rawName, "drawable", config.packageName);
            }
            if (id == 0) id = targetRes.getIdentifier(rawName, "mipmap", config.packageName);
            if (id == 0) id = targetRes.getIdentifier(rawName, "drawable", config.packageName);
            if (id == 0) continue;
            try {
                Drawable d = targetRes.getDrawable(id, null);
                if (d == null) continue;
                int[] px = renderDrawablePixels48(d);
                if (px != null) {
                    String d16 = SnapshotRedactor.computeIconDigest16(px);
                    out.put(rawName, new ReferenceIconSample(
                            rawName, match.action(), match.lockState(), match.direction(), d16, px));
                }
            } catch (RuntimeException ignored) {
                // Ignore missing/unrenderable variant.
            }
        }
        return out;
    }

    private static int[] renderDrawablePixels48(Drawable drawable) {
        Rect saved = drawable.copyBounds();
        Bitmap bmp = Bitmap.createBitmap(ICON_SIZE, ICON_SIZE, Bitmap.Config.ARGB_8888);
        try {
            drawable.setBounds(0, 0, ICON_SIZE, ICON_SIZE);
            drawable.draw(new Canvas(bmp));
            int[] px = new int[ICON_SIZE * ICON_SIZE];
            bmp.getPixels(px, 0, ICON_SIZE, 0, 0, ICON_SIZE, ICON_SIZE);
            return px;
        } catch (RuntimeException failed) {
            return null;
        } finally {
            drawable.setBounds(saved);
            bmp.recycle();
        }
    }

    static byte[] decodeBase64PngOrNull(String base64) {
        if (base64 == null || base64.isEmpty()) return null;
        try {
            return Base64.getDecoder().decode(base64);
        } catch (IllegalArgumentException bad) {
            return null;
        }
    }
}
